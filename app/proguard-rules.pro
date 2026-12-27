# Keep this file intentionally small. Add narrowly-scoped rules only when
# the native inference runtime is integrated and its reflection needs are known.

# JNI method names are resolved by their exact class and native method names.
-keep class app.guide.assistant.model.MnnNative { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
