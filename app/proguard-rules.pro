# TDLib resolves these classes and methods by name through JNI.
-keep class org.drinkless.tdlib.JsonClient { *; }
-keep interface org.drinkless.tdlib.JsonClient$LogMessageHandler { *; }
-keep class * implements org.drinkless.tdlib.JsonClient$LogMessageHandler { *; }
