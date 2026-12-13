# sherpa-onnx: its native code looks up these classes, fields and methods by name.
-keep class com.k2fsa.sherpa.onnx.** { *; }

# Anthropic SDK: Jackson builds requests and reads replies by reflection.
-keep class com.anthropic.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod,RuntimeVisible*Annotations*

# The app's own code (bridged to React Native and called from the manifest).
-keep class com.pocketpilot.app.** { *; }

# Classes the SDK's optional extras mention but Android doesn't ship.
-dontwarn com.google.auto.value.**
-dontwarn java.beans.**
-dontwarn java.lang.reflect.AnnotatedType
-dontwarn java.lang.reflect.AnnotatedParameterizedType

# Jackson's Kotlin module reads Kotlin metadata through kotlin-reflect.
-keep class kotlin.Metadata { *; }
-keep class kotlin.reflect.** { *; }
-dontwarn kotlin.reflect.**
