"""识别层：模板匹配、特征匹配、找色、OCR、相对坐标等。

所有识别都在 **参考分辨率**（默认 1920x1080）下进行，
设备截图会先缩放到参考分辨率，因此模板与坐标可以跨设备复用。
"""

from __future__ import annotations

import random
from abc import ABC, abstractmethod
from typing import Any, Dict, List, Optional, Sequence, Tuple

import cv2
import numpy as np

from .context import Box, HitResult, TaskContext
from .logger import logger

# 模板匹配算法 -> cv2 方法名（与 MaaFramework 的 method 取值一致）
MATCH_METHODS = {
    1: "TM_SQDIFF",
    2: "TM_SQDIFF_NORMED",
    3: "TM_CCORR_NORMED",
    4: "TM_CCORR",
    5: "TM_CCOEFF_NORMED",
    6: "TM_CCOEFF",
    7: "TM_NORMED_SQDIFF",
}

_CV_METHODS = {
    name: getattr(cv2, name)
    for name in (
        "TM_SQDIFF",
        "TM_SQDIFF_NORMED",
        "TM_CCORR_NORMED",
        "TM_CCORR",
        "TM_CCOEFF_NORMED",
        "TM_CCOEFF",
        "TM_NORMED_SQDIFF",
    )
    if hasattr(cv2, name)
}

ORDER_BY = ("Horizontal", "Vertical", "Score", "Random", "Area")


def _as_box(values: Sequence[float]) -> Box:
    x, y, w, h = [int(round(float(v))) for v in values]
    return (x, y, w, h)


class Recognition(ABC):
    """识别算法基类。"""

    type_name = "Base"

    def __init__(self, params: Dict[str, Any], resource, ctx: TaskContext) -> None:
        self.params = params
        self.resource = resource
        self.ctx = ctx

    # -- 公共工具 -----------------------------------------------------------
    def roi(self, image: np.ndarray) -> Tuple[np.ndarray, Box]:
        """根据 roi 参数裁剪识别范围，返回 (裁剪图, 原图坐标系下的框)。"""
        roi = self.params.get("roi")
        offset = self.params.get("roi_offset") or [0, 0, 0, 0]
        h, w = image.shape[:2]
        if not roi:
            return image, (0, 0, w, h)
        x, y, rw, rh = _as_box(roi)
        x += int(offset[0])
        y += int(offset[1])
        rw += int(offset[2])
        rh += int(offset[3])
        # 支持负数坐标/尺寸（与 MaaFramework 一致）
        if x < 0:
            rw += x
            x = 0
        if y < 0:
            rh += y
            y = 0
        x0 = max(0, min(w, x))
        y0 = max(0, min(h, y))
        x1 = max(x0, min(w, x + max(0, rw)))
        y1 = max(y0, min(h, y + max(0, rh)))
        if x1 - x0 < 2 or y1 - y0 < 2:
            return image, (x0, y0, max(1, x1 - x0), max(1, y1 - y0))
        return image[y0:y1, x0:x1], (x0, y0, x1 - x0, y1 - y0)

    @staticmethod
    def _sort(results: List[HitResult], order_by: str) -> List[HitResult]:
        if order_by == "Horizontal":
            return sorted(results, key=lambda r: r.box[0])
        if order_by == "Vertical":
            return sorted(results, key=lambda r: r.box[1])
        if order_by == "Score":
            return sorted(results, key=lambda r: -r.score)
        if order_by == "Area":
            return sorted(results, key=lambda r: -(r.box[2] * r.box[3]))
        if order_by == "Random":
            random.shuffle(results)
        return results

    @abstractmethod
    def run(self, image: np.ndarray) -> List[HitResult]:
        """执行识别，返回命中列表。"""


class DirectHit(Recognition):
    """恒定命中，用于「兜底分支」——放在 next 列表末尾即代表主路径。"""

    type_name = "DirectHit"

    def run(self, image: np.ndarray) -> List[HitResult]:
        _, box = self.roi(image)
        return [HitResult(box=box, score=1.0, detail="DirectHit")]


class Relative(Recognition):
    """相对坐标命中：按比例给出矩形，永远命中。

    ``rect`` 为 [left, top, width, height] 的比例值（0~1）。
    校准向导保存的坐标会以比例形式写入 ``genshin_layout.json``，
    由本算法换算为参考分辨率下的像素。
    """

    type_name = "Relative"

    def run(self, image: np.ndarray) -> List[HitResult]:
        rect = self.params.get("rect") or self.params.get("roi")
        if not rect:
            _, box = self.roi(image)
            return [HitResult(box=box, score=1.0, detail="Relative(full)")]
        left, top, width, height = [float(v) for v in rect]
        h, w = image.shape[:2]
        x = int(round(left * w))
        y = int(round(top * h))
        bw = max(1, int(round(width * w)))
        bh = max(1, int(round(height * h)))
        return [HitResult(box=(x, y, bw, bh), score=1.0, detail="Relative")]


class TemplateMatch(Recognition):
    """模板匹配（找图）。"""

    type_name = "TemplateMatch"

    def run(self, image: np.ndarray) -> List[HitResult]:
        crop, origin = self.roi(image)
        templates = self.params.get("template")
        if isinstance(templates, str):
            templates = [templates]
        if not templates:
            logger.warning("TemplateMatch 缺少 template 参数")
            return []

        thresholds = self.params.get("threshold", 0.7)
        if not isinstance(thresholds, (list, tuple)):
            thresholds = [float(thresholds)] * len(templates)

        method = int(self.params.get("method", 5))
        use_mask = bool(self.params.get("green_mask", False))
        order_by = self.params.get("order_by", "Horizontal")
        index = int(self.params.get("index", 0))
        if order_by not in ORDER_BY:
            order_by = "Horizontal"

        results: List[HitResult] = []
        for template_name, threshold in zip(templates, thresholds):
            template = self.resource.load_template(template_name)
            if template is None:
                logger.warning(f"模板文件缺失：{template_name}，该识别视为未命中")
                continue
            found = self._match_one(crop, template, float(threshold), method, use_mask)
            for box, score in found:
                x, y, w, h = box
                results.append(
                    HitResult(
                        box=(x + origin[0], y + origin[1], w, h),
                        score=score,
                        detail=f"TemplateMatch({template_name})",
                    )
                )

        results = self._sort(results, order_by)
        if index:
            if -len(results) <= index < len(results):
                results = [results[index]]
            else:
                return []
        return results

    def _match_one(
        self,
        crop: np.ndarray,
        template: np.ndarray,
        threshold: float,
        method: int,
        use_mask: bool,
    ) -> List[Tuple[Box, float]]:
        th, tw = template.shape[:2]
        ch, cw = crop.shape[:2]
        if th > ch or tw > cw:
            return []

        if method == 10001:  # TM_SQDIFF_NORMED 的反向版本
            cv_method = cv2.TM_SQDIFF_NORMED
            invert = True
        else:
            name = MATCH_METHODS.get(method, "TM_CCOEFF_NORMED")
            cv_method = _CV_METHODS[name]
            invert = False
            # 逐通道都是纯色的模板在 CCOEFF 下分母接近 0，会满屏误命中，
            # 自动改用平方差（分数越高越匹配）
            if float(np.max(np.std(template, axis=(0, 1)))) < 1.0:
                cv_method = cv2.TM_SQDIFF_NORMED
                invert = True

        mask = None
        if use_mask:
            green = np.all(template == np.array([0, 255, 0], dtype=np.uint8), axis=2)
            if green.any():
                mask = np.where(green, 0, 255).astype(np.uint8)
                if cv_method in (cv2.TM_CCORR, cv2.TM_CCOEFF, cv2.TM_SQDIFF):
                    # 这三种方法不支持 mask，改用带 mask 的安全方法
                    cv_method = cv2.TM_CCORR_NORMED
                    mask = None

        try:
            if mask is not None:
                res = cv2.matchTemplate(crop, template, cv_method, mask=mask)
            else:
                res = cv2.matchTemplate(crop, template, cv_method)
        except cv2.error as exc:
            logger.warning(f"模板匹配异常：{exc}")
            return []

        if invert:
            scores = 1.0 - res
        else:
            scores = res

        # 非极大值抑制：把同一目标周围的相邻像素合并成一个结果
        ys, xs = np.where(scores >= threshold)
        if len(xs) == 0:
            return []
        values = scores[ys, xs]
        order = np.argsort(-values)
        min_dx = max(4, int(tw * 0.6))
        min_dy = max(4, int(th * 0.6))
        picked: List[Tuple[int, int]] = []
        hits: List[Tuple[Box, float]] = []
        for index in order:
            x, y = int(xs[index]), int(ys[index])
            if any(abs(x - px) < min_dx and abs(y - py) < min_dy for px, py in picked):
                continue
            picked.append((x, y))
            hits.append(((x, y, tw, th), float(scores[y, x])))
            if len(hits) >= 50:
                break
        return hits


class FeatureMatch(Recognition):
    """特征匹配：对缩放、轻微形变更鲁棒。"""

    type_name = "FeatureMatch"

    def run(self, image: np.ndarray) -> List[HitResult]:
        crop, origin = self.roi(image)
        template = self.resource.load_template(self.params.get("template", ""))
        if template is None:
            logger.warning(f"模板文件缺失：{self.params.get('template')}")
            return []

        detector_name = self.params.get("detector", "ORB")
        ratio = float(self.params.get("ratio", 0.6))
        count = int(self.params.get("count", 4))

        detector = _make_detector(detector_name)
        if detector is None:
            return []

        kp1, des1 = detector.detectAndCompute(self._gray(crop), None)
        kp2, des2 = detector.detectAndCompute(self._gray(template), None)
        if des1 is None or des2 is None or len(kp1) < 2 or len(kp2) < 2:
            return []

        matcher = cv2.BFMatcher(cv2.NORM_HAMMING, crossCheck=False)
        try:
            knn = matcher.knnMatch(des2, des1, k=2)
        except cv2.error:
            return []

        good = [m for pair in knn if len(pair) == 2 for m, n in [pair] if m.distance < ratio * n.distance]
        if len(good) < count:
            return []

        src = np.float32([kp2[m.queryIdx].pt for m in good]).reshape(-1, 1, 2)
        dst = np.float32([kp1[m.trainIdx].pt for m in good]).reshape(-1, 1, 2)
        matrix, _ = cv2.findHomography(src, dst, cv2.RANSAC, 5.0)
        if matrix is None:
            return []

        th, tw = template.shape[:2]
        corners = np.float32([[0, 0], [tw, th], [tw, 0], [0, th]]).reshape(-1, 1, 2)
        projected = cv2.perspectiveTransform(corners, matrix)
        xs = projected[:, 0, 0]
        ys = projected[:, 0, 1]
        x0, y0 = int(min(xs)), int(min(ys))
        x1, y1 = int(max(xs)), int(max(ys))
        box = (x0 + origin[0], y0 + origin[1], max(1, x1 - x0), max(1, y1 - y0))
        return [HitResult(box=box, score=len(good) / max(1, len(kp2)), detail=f"FeatureMatch({len(good)})")]

    @staticmethod
    def _gray(image: np.ndarray) -> np.ndarray:
        return cv2.cvtColor(image, cv2.COLOR_BGR2GRAY)


class ColorMatch(Recognition):
    """颜色匹配（找色）。"""

    type_name = "ColorMatch"

    def run(self, image: np.ndarray) -> List[HitResult]:
        crop, origin = self.roi(image)
        method = int(self.params.get("method", 4))  # 4 = RGB
        lower = self.params.get("lower")
        upper = self.params.get("upper")
        if lower is None or upper is None:
            logger.warning("ColorMatch 缺少 lower/upper")
            return []
        if not isinstance(lower[0], (list, tuple)):
            lower, upper = [lower], [upper]
        threshold = int(self.params.get("count", 1))

        if method == 40:  # HSV
            hsv = cv2.cvtColor(crop, cv2.COLOR_BGR2HSV)
        elif method == 6:  # GRAY
            hsv = cv2.cvtColor(crop, cv2.COLOR_BGR2GRAY)
        else:
            hsv = crop

        results: List[HitResult] = []
        for lo, hi in zip(lower, upper):
            mask = cv2.inRange(hsv, np.array(lo, dtype=np.uint8), np.array(hi, dtype=np.uint8))
            contours, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
            for contour in contours:
                x, y, w, h = cv2.boundingRect(contour)
                if w * h < threshold:
                    continue
                results.append(
                    HitResult(
                        box=(x + origin[0], y + origin[1], w, h),
                        score=1.0,
                        detail="ColorMatch",
                    )
                )
        results = self._sort(results, self.params.get("order_by", "Horizontal"))
        index = int(self.params.get("index", 0))
        if index:
            if -len(results) <= index < len(results):
                results = [results[index]]
            else:
                return []
        return results


class OcrEngine:
    """OCR 引擎接口。"""

    def recognize(self, image: np.ndarray) -> List[Tuple[str, Box, float]]:
        raise NotImplementedError


class RapidOcrEngine(OcrEngine):
    """RapidOCR（onnxruntime）引擎，支持中文，优先使用。"""

    def __init__(self) -> None:
        from rapidocr_onnxruntime import RapidOCR

        self._engine = RapidOCR()

    def recognize(self, image: np.ndarray) -> List[Tuple[str, Box, float]]:
        result, _ = self._engine(image)
        outputs: List[Tuple[str, Box, float]] = []
        for item in result or []:
            points, text, score = item[0], item[1], item[2]
            xs = [int(p[0]) for p in points]
            ys = [int(p[1]) for p in points]
            x0, y0 = min(xs), min(ys)
            x1, y1 = max(xs), max(ys)
            outputs.append((text, (x0, y0, max(1, x1 - x0), max(1, y1 - y0)), float(score)))
        return outputs


class TesseractEngine(OcrEngine):
    """Tesseract 引擎，作为 OCR 的备选方案。"""

    def __init__(self, lang: str = "chi_sim+eng") -> None:
        import pytesseract

        self._pytesseract = pytesseract
        self._lang = lang

    def recognize(self, image: np.ndarray) -> List[Tuple[str, Box, float]]:
        data = self._pytesseract.image_to_data(
            image, lang=self._lang, output_type=self._pytesseract.Output.DICT
        )
        outputs: List[Tuple[str, Box, float]] = []
        for i, text in enumerate(data["text"]):
            text = text.strip()
            if not text:
                continue
            x, y = data["left"][i], data["top"][i]
            w, h = data["width"][i], data["height"][i]
            outputs.append((text, (x, y, w, h), float(data["conf"][i]) / 100.0))
        return outputs


class OCR(Recognition):
    """文字识别。"""

    type_name = "OCR"

    _engine: Optional[OcrEngine] = None

    @classmethod
    def engine(cls) -> Optional[OcrEngine]:
        if cls._engine is not None:
            return cls._engine
        try:
            cls._engine = RapidOcrEngine()
            logger.info("OCR 引擎：RapidOCR")
            return cls._engine
        except Exception:
            pass
        try:
            cls._engine = TesseractEngine()
            logger.info("OCR 引擎：Tesseract")
            return cls._engine
        except Exception:
            logger.warning("未找到可用的 OCR 引擎（pip install rapidocr-onnxruntime）")
            return None

    def run(self, image: np.ndarray) -> List[HitResult]:
        crop, origin = self.roi(image)
        engine = self.engine()
        if engine is None:
            return []
        results: List[HitResult] = []
        for text, box, score in engine.recognize(crop):
            if not text.strip():
                continue
            x, y, w, h = box
            results.append(
                HitResult(
                    box=(x + origin[0], y + origin[1], w, h),
                    score=score,
                    detail=text,
                )
            )
        return results


class And(Recognition):
    """组合识别：所有子节点都命中才算命中（子节点用节点名引用）。"""

    type_name = "And"

    def run(self, image: np.ndarray) -> List[HitResult]:
        nodes = self.params.get("nodes") or []
        results: List[HitResult] = []
        for node_name in nodes:
            sub = self.resource.build_recognition(node_name, self.ctx)
            if sub is None:
                return []
            hits = sub.run(image)
            if not hits:
                return []
            results.extend(hits)
        return results


class Or(Recognition):
    """组合识别：任一子节点命中即命中。"""

    type_name = "Or"

    def run(self, image: np.ndarray) -> List[HitResult]:
        nodes = self.params.get("nodes") or []
        for node_name in nodes:
            sub = self.resource.build_recognition(node_name, self.ctx)
            if sub is None:
                continue
            hits = sub.run(image)
            if hits:
                return hits
        return []


class CustomRecognition(Recognition):
    """自定义识别：交给 Python 回调处理。"""

    type_name = "Custom"

    def run(self, image: np.ndarray) -> List[HitResult]:
        name = self.params.get("name", "")
        callback = self.resource.custom_recognitions.get(name)
        if callback is None:
            logger.warning(f"未注册的自定义识别：{name}")
            return []
        raw = callback(image, self.ctx, dict(self.params))
        results: List[HitResult] = []
        for item in raw or []:
            if isinstance(item, HitResult):
                results.append(item)
            else:
                results.append(HitResult(box=_as_box(item[0]), score=float(item[1]), detail=str(item[2])))
        return results


def _make_detector(name: str):
    if name == "ORB":
        return cv2.ORB_create()
    if name == "AKAZE":
        return cv2.AKAZE_create()
    if name == "BRISK":
        return cv2.BRISK_create()
    if name == "SIFT" and hasattr(cv2, "SIFT_create"):
        return cv2.SIFT_create()
    return cv2.ORB_create()


RECOGNITION_TYPES: Dict[str, type] = {
    "DirectHit": DirectHit,
    "Relative": Relative,
    "TemplateMatch": TemplateMatch,
    "FeatureMatch": FeatureMatch,
    "ColorMatch": ColorMatch,
    "OCR": OCR,
    "And": And,
    "Or": Or,
    "Custom": CustomRecognition,
}
