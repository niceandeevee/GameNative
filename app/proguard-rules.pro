# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Names are obfuscated; keep line numbers so crash logs can be decoded with the build's mapping.txt
# (published next to the APK by the Build Modern APK workflow).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# JavaSteam: R8 may drop classes the app never reaches (most of the generated protobuf messages and
# unified services), but any class it keeps stays whole. JavaSteam reflects only on classes it is handed
# as Class objects, never on names: newBuilder() on protobuf messages (ClientMsgProtobuf), no-arg
# constructors of handlers, message bodies and headers, the UnifiedService(SteamUnifiedMessages)
# constructor (SteamUnifiedMessages.createService), and the code field / from() method of enums
# (KeyValue.asEnum). Protobuf's own reflection (FieldAccessorTable, toString) looks up getters and
# setters by name, which keeping every member of the surviving classes also covers.
-keepclassmembers class in.dragonbra.javasteam.** { *; }
# The same reflection reaches the app's own subclasses (app.gamenative.steam.CloudConfigStoreService is
# built through createService), so their constructors must survive too.
-keepclassmembers class * extends in.dragonbra.javasteam.steam.handlers.steamunifiedmessages.UnifiedService {
    <init>(...);
}
-keepclassmembers class * extends in.dragonbra.javasteam.steam.handlers.ClientMsgHandler {
    <init>();
}

# SpongyCastle: JavaSteam's CryptoHelper loads the provider by name, and the provider builds its algorithm
# classes by name too, so keep them whole (R8 full mode would otherwise drop their constructors).
-keep class org.spongycastle.** { *; }
-dontwarn org.spongycastle.jce.provider.X509LDAPCertStoreSpi
-dontwarn org.spongycastle.x509.util.LDAPStoreHelper

# Winlator's emulator core talks to its native libraries in both directions. Instead of keeping the
# whole package as written, R8 may optimize it, except for what native code or reflection reaches:
# - classes that declare native methods: kept whole by the "-if class * { native <methods>; }" rule
#   further down (their natives, and the callbacks/fields their library reads back, e.g.
#   XConnectorEpoll.handleNewConnection, GPUImage/AHBImage.setStride, VortekRendererComponent's
#   getWindowWidth/getWindowHardwareBuffer); the names of classes in native descriptors are kept too.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
# - classes native code finds by name (FindClass): com/winlator/core/AppUtils and
#   com/winlator/contents/AdrenotoolsManager, kept whole further down. No other "com/winlator/"
#   string exists in any bundled .so (main and modern jniLibs).
# - members native code may look up by name (GetMethodID/GetFieldID/GetStatic*ID) on objects passed in
#   from Java. Some libraries are prebuilt without source here (libvortekrenderer, libwinlator,
#   libwinlator_11, libhook_impl, libmain_hook), so this list is every identifier string found in
#   any bundled .so (strings of main/ and modern/ jniLibs/arm64-v8a) that also occurs in the
#   com.winlator sources, minus Java keywords and capitalised type/constant names. Keeping a name
#   that native code never uses only costs that member its renaming/optimization.
#   Regenerate after adding a JNI callback whose name is not listed:
#   comm -12 <(tokens of com/winlator sources) <(strings of every .so | identifiers)
-keepclassmembers class com.winlator.** {
    *** abs(...); *** accept(...); *** access(...); *** action(...); *** actions(...); *** add(...);
    *** abs; *** accept; *** access; *** action; *** actions; *** add;
    *** addAncillaryFd(...); *** address(...); *** adjusted(...); *** adrenotools(...); *** after(...); *** alert(...);
    *** addAncillaryFd; *** address; *** adjusted; *** adrenotools; *** after; *** alert;
    *** all(...); *** allocate(...); *** alpha(...); *** analog(...); *** ancillaryFds(...); *** any(...);
    *** all; *** allocate; *** alpha; *** analog; *** ancillaryFds; *** any;
    *** api(...); *** append(...); *** arg(...); *** args(...); *** array(...); *** ashmemCreateRegion(...);
    *** api; *** append; *** arg; *** args; *** array; *** ashmemCreateRegion;
    *** assign(...); *** atan2(...); *** atomic(...); *** attach(...); *** attr(...); *** auto(...);
    *** assign; *** atan2; *** atomic; *** attach; *** attr; *** auto;
    *** available(...); *** axis(...); *** back(...); *** backslash(...); *** base(...); *** before(...);
    *** available; *** axis; *** back; *** backslash; *** base; *** before;
    *** best(...); *** bias(...); *** bind(...); *** blank(...); *** bool(...); *** brightness(...);
    *** best; *** bias; *** bind; *** blank; *** bool; *** brightness;
    *** buf(...); *** buffer(...); *** button(...); *** cache(...); *** callback(...); *** cancel(...);
    *** buf; *** buffer; *** button; *** cache; *** callback; *** cancel;
    *** canonical(...); *** cap(...); *** capabilities(...); *** capacity(...); *** card(...); *** ceil(...);
    *** canonical; *** cap; *** capabilities; *** capacity; *** card; *** ceil;
    *** center(...); *** channels(...); *** check(...); *** chmod(...); *** chunk(...); *** clamp(...);
    *** center; *** channels; *** check; *** chmod; *** chunk; *** clamp;
    *** clear(...); *** client(...); *** clock(...); *** close(...); *** closeFd(...); *** clp(...);
    *** clear; *** client; *** clock; *** close; *** closeFd; *** clp;
    *** color(...); *** comma(...); *** commit(...); *** compare(...); *** con0(...); *** con1(...);
    *** color; *** comma; *** commit; *** compare; *** con0; *** con1;
    *** con2(...); *** con3(...); *** conf(...); *** consume(...); *** context(...); *** contrast(...);
    *** con2; *** con3; *** conf; *** consume; *** context; *** contrast;
    *** control(...); *** cookie(...); *** coord(...); *** copy(...); *** core(...); *** corrupt(...);
    *** control; *** cookie; *** coord; *** copy; *** core; *** corrupt;
    *** cos(...); *** count(...); *** createHardwareBuffer(...); *** createImageKHR(...); *** createMemoryFd(...); *** createVkContext(...);
    *** cos; *** count; *** createHardwareBuffer; *** createImageKHR; *** createMemoryFd; *** createVkContext;
    *** created(...); *** daemonize(...); *** data(...); *** debug(...); *** delete(...); *** delta(...);
    *** created; *** daemonize; *** data; *** debug; *** delete; *** delta;
    *** description(...); *** dest(...); *** destination(...); *** destroy(...); *** destroyVkContext(...); *** device(...);
    *** description; *** dest; *** destination; *** destroy; *** destroyVkContext; *** device;
    *** devices(...); *** diagnostic(...); *** diff(...); *** digit(...); *** dir(...); *** dirR(...);
    *** devices; *** diagnostic; *** diff; *** digit; *** dir; *** dirR;
    *** dirX(...); *** dirY(...); *** dirname(...); *** disabled(...); *** dist(...); *** distance(...);
    *** dirX; *** dirY; *** dirname; *** disabled; *** dist; *** distance;
    *** dll(...); *** dlopen(...); *** done(...); *** dot(...); *** down(...); *** dst(...);
    *** dll; *** dlopen; *** done; *** dot; *** down; *** dst;
    *** dup(...); *** dword(...); *** edges(...); *** effectId(...); *** effectMask(...); *** eglChooseConfig(...);
    *** dup; *** dword; *** edges; *** effectId; *** effectMask; *** eglChooseConfig;
    *** eglCreateContext(...); *** eglGetDisplay(...); *** eglInitialize(...); *** eglMakeCurrent(...); *** empty(...); *** enable(...);
    *** eglCreateContext; *** eglGetDisplay; *** eglInitialize; *** eglMakeCurrent; *** empty; *** enable;
    *** enabled(...); *** end(...); *** epollThread(...); *** equivalent(...); *** err(...); *** error(...);
    *** enabled; *** end; *** epollThread; *** equivalent; *** err; *** error;
    *** event(...); *** events(...); *** evshim(...); *** execute(...); *** exit(...); *** exp(...);
    *** event; *** events; *** evshim; *** execute; *** exit; *** exp;
    *** exp2(...); *** exposedDeviceExtensions(...); *** ext(...); *** factor(...); *** fail(...); *** failure(...);
    *** exp2; *** exposedDeviceExtensions; *** ext; *** factor; *** fail; *** failure;
    *** file(...); *** filename(...); *** find(...); *** first(...); *** five(...); *** floor(...);
    *** file; *** filename; *** find; *** first; *** five; *** floor;
    *** flush(...); *** flushFrontbuffer(...); *** format(...); *** formats(...); *** four(...); *** fp16(...);
    *** flush; *** flushFrontbuffer; *** format; *** formats; *** four; *** fp16;
    *** frac(...); *** frame(...); *** free(...); *** from(...); *** front(...); *** future(...);
    *** frac; *** frame; *** free; *** from; *** front; *** future;
    *** game(...); *** gamma(...); *** generate(...); *** geometry(...); *** get(...); *** getAbsolutePath(...);
    *** game; *** gamma; *** generate; *** geometry; *** get; *** getAbsolutePath;
    *** getBuffer(...); *** getElements(...); *** getFilesDir(...); *** getLibraryName(...); *** getName(...); *** getNativeLibDir(...);
    *** getBuffer; *** getElements; *** getFilesDir; *** getLibraryName; *** getName; *** getNativeLibDir;
    *** getSharedEGLContext(...); *** getWindowHardwareBuffer(...); *** getWindowHeight(...); *** getWindowWidth(...); *** gets(...); *** glActiveTexture(...);
    *** getSharedEGLContext; *** getWindowHardwareBuffer; *** getWindowHeight; *** getWindowWidth; *** gets; *** glActiveTexture;
    *** glAttachShader(...); *** glBindBuffer(...); *** glBindFramebuffer(...); *** glBindTexture(...); *** glBufferData(...); *** glCheckFramebufferStatus(...);
    *** glAttachShader; *** glBindBuffer; *** glBindFramebuffer; *** glBindTexture; *** glBufferData; *** glCheckFramebufferStatus;
    *** glClear(...); *** glClearColor(...); *** glCompileShader(...); *** glCreateProgram(...); *** glCreateShader(...); *** glDeleteBuffers(...);
    *** glClear; *** glClearColor; *** glCompileShader; *** glCreateProgram; *** glCreateShader; *** glDeleteBuffers;
    *** glDeleteFramebuffers(...); *** glDeleteProgram(...); *** glDeleteShader(...); *** glDeleteTextures(...); *** glDepthMask(...); *** glDisable(...);
    *** glDeleteFramebuffers; *** glDeleteProgram; *** glDeleteShader; *** glDeleteTextures; *** glDepthMask; *** glDisable;
    *** glDisableVertexAttribArray(...); *** glDrawArrays(...); *** glEnable(...); *** glEnableVertexAttribArray(...); *** glFramebufferTexture2D(...); *** glFrontFace(...);
    *** glDisableVertexAttribArray; *** glDrawArrays; *** glEnable; *** glEnableVertexAttribArray; *** glFramebufferTexture2D; *** glFrontFace;
    *** glGenBuffers(...); *** glGenFramebuffers(...); *** glGenTextures(...); *** glGetAttribLocation(...); *** glGetShaderInfoLog(...); *** glGetShaderiv(...);
    *** glGenBuffers; *** glGenFramebuffers; *** glGenTextures; *** glGetAttribLocation; *** glGetShaderInfoLog; *** glGetShaderiv;
    *** glGetString(...); *** glGetUniformLocation(...); *** glLinkProgram(...); *** glPixelStorei(...); *** glScissor(...); *** glShaderSource(...);
    *** glGetString; *** glGetUniformLocation; *** glLinkProgram; *** glPixelStorei; *** glScissor; *** glShaderSource;
    *** glTexImage2D(...); *** glTexParameteri(...); *** glTexSubImage2D(...); *** glUniform1f(...); *** glUniform1i(...); *** glUseProgram(...);
    *** glTexImage2D; *** glTexParameteri; *** glTexSubImage2D; *** glUniform1f; *** glUniform1i; *** glUseProgram;
    *** glVertexAttribPointer(...); *** glViewport(...); *** gl_FragCoord(...); *** gl_Position(...); *** gndrm(...); *** gnoverlay(...);
    *** glVertexAttribPointer; *** glViewport; *** gl_FragCoord; *** gl_Position; *** gndrm; *** gnoverlay;
    *** gone(...); *** grow(...); *** half(...); *** handle(...); *** handleConnectionShutdown(...); *** handleExistingConnection(...);
    *** gone; *** grow; *** half; *** handle; *** handleConnectionShutdown; *** handleExistingConnection;
    *** handleExtraDataRequest(...); *** handleNewConnection(...); *** handler(...); *** headphone(...); *** here(...); *** highp(...);
    *** handleExtraDataRequest; *** handleNewConnection; *** handler; *** headphone; *** here; *** highp;
    *** how(...); *** identifier(...); *** idle(...); *** idx(...); *** imageCacheSize(...); *** immediate(...);
    *** how; *** identifier; *** idle; *** idx; *** imageCacheSize; *** immediate;
    *** inf(...); *** info(...); *** inout(...); *** input(...); *** inputSizeInPixels(...); *** inputViewportInPixels(...);
    *** inf; *** info; *** inout; *** input; *** inputSizeInPixels; *** inputViewportInPixels;
    *** insert(...); *** instance(...); *** int32_t(...); *** internal(...); *** interrupted(...); *** invalid(...);
    *** insert; *** instance; *** int32_t; *** internal; *** interrupted; *** invalid;
    *** iterator(...); *** key(...); *** keymap(...); *** keys(...); *** kill(...); *** killConnection(...);
    *** iterator; *** key; *** keymap; *** keys; *** kill; *** killConnection;
    *** label(...); *** last(...); *** lazy(...); *** leave(...); *** left(...); *** len(...);
    *** label; *** last; *** lazy; *** leave; *** left; *** len;
    *** len2(...); *** lenX(...); *** lenY(...); *** length(...); *** lib(...); *** license(...);
    *** len2; *** lenX; *** lenY; *** length; *** lib; *** license;
    *** lines(...); *** link(...); *** list(...); *** listen(...); *** load(...); *** lob(...);
    *** lines; *** link; *** list; *** listen; *** load; *** lob;
    *** localhost(...); *** lock(...); *** log(...); *** log10(...); *** look(...); *** lower(...);
    *** localhost; *** lock; *** log; *** log10; *** look; *** lower;
    *** lowest(...); *** luma(...); *** lumaNE(...); *** lumaSW(...); *** mailbox(...); *** main(...);
    *** lowest; *** luma; *** lumaNE; *** lumaSW; *** mailbox; *** main;
    *** map(...); *** mask(...); *** max(...); *** max4(...); *** maxDeviceMemory(...); *** mem(...);
    *** map; *** mask; *** max; *** max4; *** maxDeviceMemory; *** mem;
    *** message(...); *** microphone(...); *** min(...); *** min4(...); *** mkdir(...); *** mode(...);
    *** message; *** microphone; *** min; *** min4; *** mkdir; *** mode;
    *** modifiers(...); *** module(...); *** monitor(...); *** mono(...); *** motion(...); *** move(...);
    *** modifiers; *** module; *** monitor; *** mono; *** motion; *** move;
    *** msg(...); *** multiplier(...); *** name(...); *** newline(...); *** next(...); *** none(...);
    *** msg; *** multiplier; *** name; *** newline; *** next; *** none;
    *** normalize(...); *** off(...); *** offset(...); *** offsets(...); *** onScanoutFrameComplete(...); *** one(...);
    *** normalize; *** off; *** offset; *** offsets; *** onScanoutFrameComplete; *** one;
    *** opaque(...); *** open(...); *** openat(...); *** orientation(...); *** other(...); *** out(...);
    *** opaque; *** open; *** openat; *** orientation; *** other; *** out;
    *** output(...); *** outputSizeInPixels(...); *** override(...); *** packet(...); *** pair(...); *** param(...);
    *** output; *** outputSizeInPixels; *** override; *** packet; *** pair; *** param;
    *** parse(...); *** parseNumber(...); *** patch(...); *** path(...); *** performance_mode(...); *** period(...);
    *** parse; *** parseNumber; *** patch; *** path; *** performance_mode; *** period;
    *** permissions(...); *** phone(...); *** pid(...); *** pipe(...); *** pipeline(...); *** pix(...);
    *** permissions; *** phone; *** pid; *** pipe; *** pipeline; *** pix;
    *** pointer(...); *** points(...); *** poll(...); *** pollThread(...); *** pool(...); *** port(...);
    *** pointer; *** points; *** poll; *** pollThread; *** pool; *** port;
    *** pos(...); *** positions(...); *** pow(...); *** precision(...); *** prev(...); *** profile(...);
    *** pos; *** positions; *** pow; *** precision; *** prev; *** profile;
    *** ptr(...); *** pulseaudio(...); *** push(...); *** puts(...); *** raise(...); *** range(...);
    *** ptr; *** pulseaudio; *** push; *** puts; *** raise; *** range;
    *** rate(...); *** ratio(...); *** raw(...); *** read(...); *** readByte(...); *** reason(...);
    *** rate; *** ratio; *** raw; *** read; *** readByte; *** reason;
    *** reference(...); *** reflect(...); *** release(...); *** remove(...); *** rename(...); *** replace(...);
    *** reference; *** reflect; *** release; *** remove; *** rename; *** replace;
    *** require(...); *** res(...); *** reserve(...); *** reset(...); *** resize(...); *** resourceMemoryType(...);
    *** require; *** res; *** reserve; *** reset; *** resize; *** resourceMemoryType;
    *** result(...); *** results(...); *** resuming(...); *** ret(...); *** rewind(...); *** rgb(...);
    *** result; *** results; *** resuming; *** ret; *** rewind; *** rgb;
    *** rgba(...); *** right(...); *** round(...); *** s16le(...); *** sampler2D(...); *** samplers(...);
    *** rgba; *** right; *** round; *** s16le; *** sampler2D; *** samplers;
    *** scale(...); *** scanline(...); *** screenHeight(...); *** screenWidth(...); *** second(...); *** send(...);
    *** scale; *** scanline; *** screenHeight; *** screenWidth; *** second; *** send;
    *** setStride(...); *** setSwapchainFence(...); *** setenv(...); *** shader(...); *** shape(...); *** shared(...);
    *** setStride; *** setSwapchainFence; *** setenv; *** shader; *** shape; *** shared;
    *** sharpness(...); *** shift(...); *** shutdown(...); *** sign(...); *** signal(...); *** sin(...);
    *** sharpness; *** shift; *** shutdown; *** sign; *** signal; *** sin;
    *** sink(...); *** size(...); *** slot(...); *** socket(...); *** sound(...); *** source(...);
    *** sink; *** size; *** slot; *** socket; *** sound; *** source;
    *** space(...); *** speaker(...); *** spec(...); *** spirv(...); *** sqrt(...); *** src(...);
    *** space; *** speaker; *** spec; *** spirv; *** sqrt; *** src;
    *** start(...); *** startsWith(...); *** stat(...); *** state(...); *** status(...); *** stderr(...);
    *** start; *** startsWith; *** stat; *** state; *** status; *** stderr;
    *** stdout(...); *** step(...); *** store(...); *** str(...); *** stream(...); *** streams(...);
    *** stdout; *** step; *** store; *** str; *** stream; *** streams;
    *** stretch(...); *** string(...); *** struct(...); *** success(...); *** surface(...); *** suspend(...);
    *** stretch; *** string; *** struct; *** success; *** surface; *** suspend;
    *** swap(...); *** swapchain(...); *** symbol(...); *** symlink(...); *** sync(...); *** system(...);
    *** swap; *** swapchain; *** symbol; *** symlink; *** sync; *** system;
    *** tab(...); *** tag(...); *** target(...); *** temp(...); *** texcoord(...); *** texture2D(...);
    *** tab; *** tag; *** target; *** temp; *** texcoord; *** texture2D;
    *** three(...); *** threshold(...); *** time(...); *** timer(...); *** title(...); *** tmp(...);
    *** three; *** threshold; *** time; *** timer; *** title; *** tmp;
    *** two(...); *** type(...); *** uint16_t(...); *** uint32_t(...); *** uint8_t(...); *** unexpected(...);
    *** two; *** type; *** uint16_t; *** uint32_t; *** uint8_t; *** unexpected;
    *** unknown(...); *** unlock(...); *** unsetenv(...); *** update(...); *** updateWindowContent(...); *** upper(...);
    *** unknown; *** unlock; *** unsetenv; *** update; *** updateWindowContent; *** upper;
    *** used(...); *** user(...); *** value(...); *** values(...); *** variable(...); *** vec2(...);
    *** used; *** user; *** value; *** values; *** variable; *** vec2;
    *** vec3(...); *** vec4(...); *** vector(...); *** vendor(...); *** verbose(...); *** version(...);
    *** vec3; *** vec4; *** vector; *** vendor; *** verbose; *** version;
    *** vkCreateDevice(...); *** vkMaxVersion(...); *** volume(...); *** wait(...); *** warning(...); *** warp(...);
    *** vkCreateDevice; *** vkMaxVersion; *** volume; *** wait; *** warning; *** warp;
    *** wav(...); *** what(...); *** window(...); *** winlator_cursor(...); *** winlator_game(...); *** write(...);
    *** wav; *** what; *** window; *** winlator_cursor; *** winlator_game; *** write;
    *** x11(...); *** zero(...); *** zro(...);
    *** x11; *** zero; *** zro;
}
# - Parcelable: WineInfo.CREATOR is read by name by the framework.
-keepclassmembers class com.winlator.** implements android.os.Parcelable {
    public static final ** CREATOR;
}
# - reflection: only Container.getLanguage (kept further down); BionicProgramLauncherComponent and
#   ProcessHelper reflect on framework/JDK classes only. Nothing in AndroidManifest.xml, res/ or
#   assets/ names a com.winlator class, and the package uses no Java serialization, Gson or
#   kotlinx.serialization. Enum valueOf()/values() are covered by the default optimize rules.

# JavaSteam class names: SteamService reaches LogManager through Class.forName, and
# LicenseSerializer stores JavaSteam objects with Java serialization, which records class names.
-keepnames class in.dragonbra.javasteam.**
# Workshop downloads go through DepotDownloader, which was never run with optimized R8 before;
# keep it whole (it is small) so nothing it reaches by reflection or serialization is dropped.
-keep class in.dragonbra.javasteam.depotdownloader.** { *; }
# Protobuf's runtime loads some of its own classes by name and reflects on generated messages.
-keep class com.google.protobuf.** { *; }

# Native-backed libraries whose JNI code constructs classes and reads fields by name.
# zstd-jni: optimizing R8 once left ZstdInputStream without its inner stream and hung extraction.
-keep class com.github.luben.zstd.** { *; }
-keep class me.zhanghai.android.libarchive.** { *; }

# RadialMenuCoordinator copies the view-tree owners onto its overlay through these classes by name.
-keep class androidx.lifecycle.ViewTreeLifecycleOwner { *; }
-keep class androidx.lifecycle.ViewTreeViewModelStoreOwner { *; }
-keep class androidx.savedstate.ViewTreeSavedStateRegistryOwner { *; }

# Error messages show exception class names to the user.
-keepnames class * extends java.lang.Throwable

# Timber Logging
-keep class timber.log.Timber { *; }
-keep class app.gamenative.ReleaseTree { *; }

# gn-download JNI bridge (libgndownload.so): the Rust engine resolves these classes by their
# JNI-mangled names (Java_app_gamenative_service_download_Native*_native*) and calls the
# listener methods (onProgress/onComplete/onVerifying/onLog/onBytes/onPlan/onAssemblyProgress/
# getCdnAuthToken/refreshManifestRequestCode) by name from native threads. Nothing in bytecode
# invokes the overrides, so R8 shrinking removes/renames them in release builds (debug works
# because it isn't minified) — keep the whole bridge package.
-keep class app.gamenative.service.download.** { *; }

# gndrm display daemon (libgamenative_drm.so): the Rust daemon resolves the callback class by its
# JNI name — FindClass("app/gamenative/display/GameNativeDrm") — and calls two no-arg static
# methods on it by name from native threads (GetStaticMethodID + CallStaticVoidMethodA): the
# booting-splash upcall and the per-published-frame upcall. Nothing in bytecode invokes either
# method (the native daemon is the only caller), so R8 shrinking removes them in
# release builds (debug is unminified). The class itself is reached from Kotlin/Java through its
# native* entry points, so the callbacks need an explicit keep; the native members need their
# names pinned because the JVM derives the symbol it looks up in the daemon from class and method
# name, so a rename breaks the pairing silently at runtime. keepnames pins the class name the
# daemon passes to FindClass.
-keepclassmembers class app.gamenative.display.GameNativeDrm {
    public static void clearBootingSplash();
    public static void onFramePublished();
    native <methods>;
}
-keepnames class app.gamenative.display.GameNativeDrm


# Samsung Performance SDK (bundled stub jar, referenced by powercontrol Samsung driver)
-keep class com.samsung.sdk.sperf.** { *; }
-dontwarn com.samsung.sdk.sperf.**

# --- Optimizing R8 (proguard-android-optimize.txt) ---------------------------------------------
# With optimization R8 may inline, merge classes and drop or reorder parameters. Native code looks
# Java members up by name and signature (GetMethodID / GetFieldID), which nothing in bytecode shows,
# so every class that declares native methods is kept whole: its natives and the callbacks and
# fields the same native library reaches back into (XConnectorEpoll.handleNewConnection,
# GPUImage/AHBImage.setStride, VirGLRendererComponent.flushFrontbuffer, ...).
-if class * { native <methods>; }
-keep class <1> { *; }

# Constructed and called from libwinlator / libextras by name.
-keep class com.winlator.contents.AdrenotoolsManager { *; }
-keep class com.winlator.core.AppUtils { *; }

# SteamUtils reads the container language through reflection (getMethod("getLanguage")).
-keepclassmembers class com.winlator.container.Container {
    public java.lang.String getLanguage();
}

# WireGuard tunnel (in-app WARP VPN): JNI into libwg-go and the manifest-declared VpnService; the AAR ships no keep rules.
-keep class com.wireguard.android.backend.** { *; }
-keep class com.wireguard.config.** { *; }
-keep class com.wireguard.crypto.** { *; }

# --- Release-only speed rules -------------------------------------------------------------------
# Debug/verbose logs: ReleaseTree drops anything below INFO, so remove the calls (and the message
# strings they build) instead of building them only to throw them away. Kotlin calls go through
# Timber.Forest, Java through the static Timber methods, tagged logs through Timber.Tree.
-assumenosideeffects class timber.log.Timber {
    public static void d(...);
    public static void v(...);
}
-assumenosideeffects class timber.log.Timber$Forest {
    public void d(...);
    public void v(...);
}
-assumenosideeffects class timber.log.Timber$Tree {
    public void d(...);
    public void v(...);
}

# Kotlin's generated null checks on parameters and platform-type values (app and libraries). A null
# would still fail, just at first use instead of at the method entry. Explicit !! checks
# (Intrinsics.checkNotNull) are left in.
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkParameterIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullParameter(java.lang.Object, java.lang.String);
    public static void checkExpressionValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkNotNullExpressionValue(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String);
    public static void checkReturnedValueIsNotNull(java.lang.Object, java.lang.String, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String);
    public static void checkFieldIsNotNull(java.lang.Object, java.lang.String, java.lang.String);
}

# Move every class R8 may rename into one package: shorter names, smaller dex, faster class lookup.
# Classes reached by name (native code, reflection, the manifest) are pinned by the rules above.
-allowaccessmodification
-repackageclasses 'gn'
