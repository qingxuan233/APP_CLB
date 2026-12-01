# 反射调用迅雷 SDK：保留我们自己的桥接类名，避免 R8 重命名导致反射失效
-keep class com.teaching.magnetplayer.engine.** { *; }
-keep class com.teaching.magnetplayer.data.** { *; }
# Room 生成代码
-keep class * extends androidx.room.RoomDatabase { *; }
# 反射使用的 SDK 类名以字符串形式出现，无需 keep（SDK 未参与编译）
-dontwarn android.content.pm.**
