# JNI entry points are looked up by name from native code.
-keepclasseswithmembernames class com.auravox.live.engine.NativeBridge {
    native <methods>;
}
