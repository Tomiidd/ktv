# Keep Room entities, DAOs, and data models
-keep class com.wildktv.app.data.** { *; }

# Keep ViewModels instantiated via reflection
-keep class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    <init>(...);
}

# Keep Media3 / ExoPlayer & OkHttp data source reflection targets
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Keep Coil image loader factory & service loaders
-keep class * implements coil.ImageLoaderFactory { *; }
-keep class * implements coil.util.FetcherServiceLoaderTarget { *; }
-keep class * implements coil.util.DecoderServiceLoaderTarget { *; }

# Keep Android StorageVolume API 26-29 reflection fallback
-dontwarn android.os.storage.StorageVolume

# Suppress harmless optional dependency warnings from OkHttp / Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
