# TDLib resolves these classes and methods by name through JNI.
-keep class org.drinkless.tdlib.JsonClient { *; }
# SnakeYAML initializes type metadata from its own package at runtime.
-keepnames class org.yaml.snakeyaml.**
-keep interface org.drinkless.tdlib.JsonClient$LogMessageHandler { *; }
-keep class * implements org.drinkless.tdlib.JsonClient$LogMessageHandler { *; }
