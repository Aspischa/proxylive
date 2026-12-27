# libbox is a native gobind binding; keep its generated Java API.
-keep class io.nekohasekai.libbox.** { *; }
-keep class go.** { *; }
-keepclassmembers class * implements io.nekohasekai.libbox.PlatformInterface { *; }
-keepclassmembers class * implements io.nekohasekai.libbox.CommandServerHandler { *; }
-keepclassmembers class * implements io.nekohasekai.libbox.CommandClientHandler { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-dontwarn io.nekohasekai.libbox.**
