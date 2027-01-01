package com.manhwatranslate

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import coil.request.CachePolicy
import com.manhwatranslate.di.AppContainer

class ManhwaTranslateApp : Application(), ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    private val startedActivities = mutableSetOf<Activity>()

    /** True while one of this app's activities is visible; the live translator skips its own UI. */
    @Volatile
    var isAppVisible: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) {
                startedActivities += activity
                isAppVisible = true
            }
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) {
                startedActivities -= activity
                isAppVisible = startedActivities.isNotEmpty()
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) {
                startedActivities -= activity
                isAppVisible = startedActivities.isNotEmpty()
            }
        })
    }

    /**
     * Ảnh trang truyện có hai kiểu dùng: lưới thumbnail trong thư viện (nhỏ, lặp lại nhiều lần
     * khi cuộn) và ảnh full-size khi mở trang. Cache lớn hơn giữ thumbnail nằm trong RAM nên
     * cuộn lên xuống không đọc lại đĩa; ảnh full-size nhanh chóng bị đẩy ra bởi LRU, đúng ý.
     */
    override fun newImageLoader(): ImageLoader {
        val lowRam = isLowRamDevice()
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(if (lowRam) 0.16 else 0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil_image_cache"))
                    .maxSizePercent(if (lowRam) 0.04 else 0.08)
                    .build()
            }
            // RGB565 tiết kiệm một nửa RAM mỗi bitmap nhưng làm ảnh truyện màu gradient bị dải;
            // chỉ đáng đánh đổi trên máy RAM thấp, nơi giữ được ảnh trong cache quan trọng hơn.
            .allowRgb565(lowRam)
            .crossfade(180)
            .respectCacheHeaders(false)
            .build()
    }

    private fun isLowRamDevice(): Boolean {
        val activityManager = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        return activityManager.isLowRamDevice
    }
}