-keep class dev.rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn moe.shizuku.**
-dontwarn dev.rikka.**

-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*
-keep class * extends com.google.gson.reflect.TypeToken { *; }
-keep class com.autopilot.app.data.** { *; }
-keepclassmembers class com.autopilot.app.data.** { <fields>; }

-keep class com.autopilot.app.tools.ToolRegistry { *; }

-keep interface com.autopilot.app.tools.JsApiHost { *; }
-keep class com.autopilot.app.tools.JsTools$JsApi { *; }

-keep class com.autopilot.app.util.SignatureGuard { *; }

-dontwarn java.beans.BeanDescriptor
-dontwarn java.beans.BeanInfo
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.Introspector
-dontwarn java.beans.PropertyDescriptor

-keep class org.mozilla.javascript.VMBridge { *; }
-keep class org.mozilla.javascript.jdk18.** { *; }
-keepclassmembers class org.mozilla.javascript.VMBridge { *; }

-keep class org.mozilla.javascript.** { *; }
-keepclassmembers class org.mozilla.javascript.** { *; }
