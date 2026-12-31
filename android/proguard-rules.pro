# Preserve readable names while R8 removes unused code and optimizes the rest.
-dontobfuscate

# LibVLC resolves Java callbacks, constructors and fields directly via JNI.
-keep class org.videolan.libvlc.** { *; }
