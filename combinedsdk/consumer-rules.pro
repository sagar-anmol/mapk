# Keep the Rust JNI entry points and the SDK's public API.
-keep class com.combinedsdk.SignedLink { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn org.xmlpull.v1.**
