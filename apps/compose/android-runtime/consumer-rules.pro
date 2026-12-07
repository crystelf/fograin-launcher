# Keep the JNI names stable: R8 may rename native methods on some AGP
# versions, which turns every call into an `UnsatisfiedLinkError` only in
# release builds. The rule is shipped to consuming apps as well.
-keepclasseswithmembernames,includedescriptorclasses class com.fograin.launcher.runtime.** {
    native <methods>;
}
