package com.maa.genshin.core

import android.content.pm.PackageManager
import android.util.Log

/**
 * 原神包名探测。
 *
 * 国服是 com.miHoYo.Yuanshen、国际服是 com.miHoYo.GenshinImpact，
 * 这里直接问系统有哪些包在，不写死。
 */
object GamePackage {

    private const val TAG = "GamePackage"

    /** 候选包名，按优先级排列。 */
    private val CANDIDATES = listOf(
        "com.miHoYo.Yuanshen",       // 国服
        "com.miHoYo.Nap",            // 正式服
        "com.miHoYo.GenshinImpact",  // 国际服
        "com.miHoYo.YuanshenCN",     // 部分渠道包
    )

    /** 探测安装的客户端包名，没装返回空串。 */
    fun detect(pm: PackageManager): String {
        for (pkg in CANDIDATES) {
            try {
                pm.getPackageInfo(pkg, 0)
                Log.i(TAG, "检测到原神客户端：$pkg")
                return pkg
            } catch (e: PackageManager.NameNotFoundException) {
                // 试下一个
            }
        }
        // 兜底：按包名前缀扫
        return try {
            pm.getInstalledPackages(0)
                .map { it.packageName }
                .firstOrNull { it.startsWith("com.miHoYo.") } ?: ""
        } catch (t: Throwable) {
            Log.w(TAG, "探测原神包名失败", t)
            ""
        }
    }
}
