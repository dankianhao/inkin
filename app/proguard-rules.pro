# ink 通过 native 层和反射访问部分类，整包保留最稳妥
-keep class androidx.ink.** { *; }
-dontwarn androidx.ink.**

# Kotlin 元数据
-keepclassmembers class **$WhenMappings { <fields>; }
