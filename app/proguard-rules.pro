# Keep Ktor / Coroutines / Media3 / Silvercast models intact under R8
-keep class com.cwmoriarty.silvercast.core.** { *; }
-keep class com.cwmoriarty.silvercast.dlna.** { *; }
-keep class com.cwmoriarty.silvercast.youtube.** { *; }
-dontwarn io.ktor.**
-dontwarn org.slf4j.**
