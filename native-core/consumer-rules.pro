# Engineered by uncoalesced
# Keep native core JNI entry points and panic-bridge exception from R8 stripping.
-keep class com.uncoalesced.stickykeys.nativecore.FluxBoardNative {
    public *;
    native <methods>;
}
-keep class com.uncoalesced.stickykeys.nativecore.DecoderNative {
    public *;
    native <methods>;
}
-keep class com.uncoalesced.stickykeys.nativecore.StickerFxNative {
    public *;
    native <methods>;
}
-keep class com.uncoalesced.stickykeys.nativecore.GifEncoderNative {
    public *;
    native <methods>;
}
-keep class com.uncoalesced.stickykeys.nativecore.TinyAsrNative {
    public *;
    native <methods>;
}
-keep class com.uncoalesced.stickykeys.nativecore.NativeCoreException { *; }
