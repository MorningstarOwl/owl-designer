package com.k2fsa.sherpa.onnx;

/**
 * Nyx's replacement for sherpa-onnx's LibraryLoader: on Android the JNI library ships in the APK
 * (app/jni/arm64-v8a, from native/fetch.sh), so a plain System.loadLibrary finds it and libonnxruntime.so.
 *
 * The other files in this directory are sherpa-onnx v2.0.4's own java-api sources (Apache-2.0, see LICENSE),
 * copied unchanged: only the classes the app uses. They match the JNI functions in its Android build.
 */
public class LibraryLoader {
    private static volatile boolean isLoaded = false;

    static synchronized void maybeLoad() {
        if (!isLoaded) {
            System.loadLibrary("sherpa-onnx-jni");
            isLoaded = true;
        }
    }
}
