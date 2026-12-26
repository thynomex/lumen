# Preserve useful release stack traces and runtime generic/annotation metadata.
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*
-renamesourcefileattribute SourceFile

# Material, Navigation, Lifecycle, Retrofit, OkHttp, Gson, Glide and FFmpegKit
# supply consumer rules. Manifest components, XML views, MediaStore framework
# classes and Hilt-generated ViewModel factories need no package-wide keeps.
# In particular, do not pin ViewModel methods or the Compose runtime.

# Gson's consumer rules retain @SerializedName fields and TypeToken signatures.
# These unannotated DTOs are persisted by PlaybackStateManager, SearchResultStore,
# SpeedDialStore, LyricsCacheManager and playlist backup. Their field names are
# an on-disk schema across release upgrades. Their methods can still optimize.
-keep,allowoptimization class com.lumen.audio.model.SongItem {
    !static !transient <fields>;
}
-keep,allowoptimization class com.lumen.audio.data.innertube.OnlineSong,com.lumen.audio.data.innertube.OnlineAlbum,com.lumen.audio.data.innertube.OnlineArtist,com.lumen.audio.data.innertube.OnlineArtistRef,com.lumen.audio.data.innertube.OnlinePlaylist {
    !static !transient <fields>;
}
-keep,allowoptimization class com.lumen.audio.data.lyrics.LyricsResult {
    <init>();
    !static !transient <fields>;
}
-keep,allowoptimization class com.lumen.audio.data.db.PlaylistEntity,com.lumen.audio.data.db.PlaylistSongEntity {
    !static !transient <fields>;
}
# Preserve allocation and generic return types for Retrofit's Gson converter.
# Gson's consumer rules cover these DTOs' @SerializedName fields.
-keep,allowoptimization,allowobfuscation class com.lumen.audio.data.lyrics.LrcLibResponse,com.lumen.audio.data.lyrics.SyncLrcResponse

# v1.8.2 reflection entry points only; AndroidX consumer rules cover @Keep.
# AndroidKeyStore loads framework providers, not renamed application classes.
# No application/provider package keep or crypto warning suppression is needed.
-keepclassmembers,allowobfuscation class com.lumen.audio.data.spotify.**,com.lumen.audio.data.lastfm.**,com.lumen.audio.data.lyrics.providers.** {
    @com.google.gson.annotations.SerializedName <fields>;
}
-keepclassmembers,allowoptimization class com.lumen.audio.** {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclasseswithmembernames,includedescriptorclasses class com.lumen.audio.service.dsp.** {
    native <methods>;
}

# Jaudiotagger constructs ID3 frame bodies from "FrameBody" + the frame ID,
# then reflects no-arg, ByteBuffer/int and copy constructors.
-keep,allowoptimization class org.jaudiotagger.tag.id3.framebody.FrameBody* {
    public <init>(...);
}
# ID3Tags.copyObject looks up each concrete tag/datatype's copy constructor.
-keepclassmembers,allowoptimization class org.jaudiotagger.tag.** {
    public <init>(...);
}
# The ASF reader registry instantiates registered readers by Class object.
-keep,allowoptimization,allowobfuscation class * implements org.jaudiotagger.audio.asf.io.ChunkReader {
    <init>();
}

# NewPipe 0.26.3 calls Rhino's interpreted VM directly. Its extractor/Jsoup
# classes have no application reflection entry points and can shrink normally.
# VMBridge and Context pass these runtime class names through Kit.classOrNull.
# ScriptRuntime also compares these cached Class values to init parameter types.
-keep,allowoptimization class org.mozilla.javascript.Context,org.mozilla.javascript.ContextFactory,org.mozilla.javascript.Function,org.mozilla.javascript.ScriptableObject
-keep,allowoptimization class org.mozilla.javascript.jdk18.VMBridge_jdk18 {
    public <init>();
}
-keep,allowoptimization class org.mozilla.javascript.Interpreter {
    public <init>();
}
-keep,allowoptimization class org.mozilla.javascript.regexp.RegExpImpl {
    public <init>();
}
# ScriptRuntime loads these types lazily. ScriptableObject discovers their
# public static init methods by name and signature.
-keep,allowoptimization class org.mozilla.javascript.NativeContinuation,org.mozilla.javascript.typedarrays.Native* {
    public static void init(org.mozilla.javascript.Context,org.mozilla.javascript.Scriptable,boolean);
    public static void init(org.mozilla.javascript.Scriptable);
}
-keepclassmembers,allowoptimization class org.mozilla.javascript.ScriptableObject {
    public java.lang.Object getExternalArrayLength();
}
# Retain the optional JSR-223 provider's service name/constructor if present.
# Android lacks javax.script; NewPipe uses Context rather than this provider.
-keep,allowoptimization class org.mozilla.javascript.engine.RhinoScriptEngineFactory {
    public <init>();
}
-keepclassmembers,allowoptimization class org.mozilla.javascript.engine.Builtins {
    public static void print(org.mozilla.javascript.Context,org.mozilla.javascript.Scriptable,java.lang.Object[],org.mozilla.javascript.Function);
}
-dontwarn javax.script.**
# Rhino probes optional desktop JavaBeans support, absent on Android.
-dontwarn java.beans.**

# SharedPreferences holds listeners weakly. A field read only at registration
# may be the only strong reference keeping future preference updates alive.
-keepclassmembers,allowobfuscation class com.lumen.audio.** {
    android.content.SharedPreferences$OnSharedPreferenceChangeListener *;
}
