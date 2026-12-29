package com.maa.genshin.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * 可框选/点选的截图视图。
 *
 * 拖拽产生矩形选区，单击产生点选。坐标以图片原始像素给出，
 * 因此保存下来的模板与参考分辨率 1:1 对应。
 */
class SelectionImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** 当前显示的截图。 */
    var bitmap: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    /** 矩形选区（图片像素坐标）。 */
    var selection: RectF? = null
        private set

    /** 单击点（图片像素坐标）。 */
    var point: android.graphics.Point? = null
        private set

    /** 拖拽开始时的位置。 */
    private var dragStart: android.graphics.Point? = null

    var onSelectionChanged: ((RectF?) -> Unit)? = null
    var onPointSelected: ((android.graphics.Point) -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4C8DFF")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val shadePaint = Paint().apply { color = Color.parseColor("#66000000") }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F0A742")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        val matrix = imageMatrix
        canvas.drawBitmap(bmp, matrix, paint)

        // 把选区反变换回视图坐标
        selection?.let { rect ->
            val viewRect = RectF()
            val inverse = android.graphics.Matrix()
            matrix.invert(inverse)
            inverse.mapRect(viewRect, rect)
            canvas.drawRect(viewRect, shadePaint)
            canvas.drawRect(viewRect, borderPaint)
        }

        point?.let { p ->
            val viewPoint = FloatArray(2)
            matrix.mapPoints(viewPoint, floatArrayOf(p.x.toFloat(), p.y.toFloat()))
            canvas.drawCircle(viewPoint[0], viewPoint[1], 14f, pointPaint)
        }
    }

    /** 图片到视图的变换矩阵。 */
    private val imageMatrix: android.graphics.Matrix
        get() {
            val bmp = bitmap ?: return android.graphics.Matrix()
            val m = android.graphics.Matrix()
            val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
            val dx = (width - bmp.width * scale) / 2f
            val dy = (height - bmp.height * scale) / 2f
            m.postScale(scale, scale)
            m.postTranslate(dx, dy)
            return m
        }

    /** 视图坐标 → 图片像素坐标。 */
    private fun toImage(x: Float, y: Float): android.graphics.Point {
        val bmp = bitmap ?: return android.graphics.Point()
        val m = imageMatrix
        val inverse = android.graphics.Matrix()
        m.invert(inverse)
        val pts = FloatArray(2)
        inverse.mapPoints(pts, floatArrayOf(x, y))
        return android.graphics.Point(
            pts[0].toInt().coerceIn(0, bmp.width - 1),
            pts[1].toInt().coerceIn(0, bmp.height - 1),
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragStart = android.graphics.Point(event.x.toInt(), event.y.toInt())
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val start = dragStart ?: return true
                val current = toImage(event.x, event.y)
                val startImage = toImage(start.x.toFloat(), start.y.toFloat())
                selection = RectF(
                    minOf(startImage.x, current.x).toFloat(),
                    minOf(startImage.y, current.y).toFloat(),
                    maxOf(startImage.x, current.x).toFloat(),
                    maxOf(startImage.y, current.y).toFloat(),
                )
                invalidate()
                onSelectionChanged?.invoke(selection)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val start = dragStart
                dragStart = null
                if (start == null) return true
                val startImage = toImage(start.x.toFloat(), start.y.toFloat())
                val endImage = toImage(event.x, event.y)
                val moved = kotlin.math.abs(endImage.x - startImage.x) + kotlin.math.abs(endImage.y - startImage.y)
                if (moved < 12) {
                    // 单击 → 点选
                    selection = null
                    point = endImage
                    invalidate()
                    onPointSelected?.invoke(endImage)
                } else {
                    point = null
                    onSelectionChanged?.invoke(selection)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    fun clearSelection() {
        selection = null
        point = null
        invalidate()
    }

    /** 按图片像素裁剪当前选区。 */
    fun cropSelection(): Bitmap? {
        val bmp = bitmap ?: return null
        val rect = selection ?: return null
        val left = rect.left.toInt().coerceIn(0, bmp.width - 1)
        val top = rect.top.toInt().coerceIn(0, bmp.height - 1)
        val right = rect.right.toInt().coerceIn(left + 1, bmp.width)
        val bottom = rect.bottom.toInt().coerceIn(top + 1, bmp.height)
        if (right - left < 4 || bottom - top < 4) return null
        return Bitmap.createBitmap(bmp, left, top, right - left, bottom - top)
    }
}
