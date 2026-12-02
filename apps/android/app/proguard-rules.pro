# PushBox R8 规则（release）
#
# 只保留"运行期按名字查找、或必须保持外部可见形状"的类；其余交给 R8 的引用分析：
# - Room 生成的 <Database>_Impl 由 Class.forName 加载 → room-runtime 自带 consumer 规则；
# - Worker 由 WorkManager 按类名恢复 → work-runtime 自带 consumer 规则；
# - App / MainActivity / PushService 由 manifest 声明 → AGP 的 aapt keep 规则。
# 所以这里只剩加密库与崩溃栈可读性两块。改动后需重跑 :app:assembleRelease，
# 并在 mapping.txt 里确认上述按名加载的类没有被改名。

# ---- 加密 ----
# pbcore 直接 import X25519/Ed25519/HKDF 的实现，理论上可按引用裁剪；
# 但 bcprov 是签名 jar、内部实现互相引用密集，整包保留换取稳定，这是安全核心依赖。
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# ---- 崩溃栈可读性（配合 mapping.txt 用 retrace 还原） ----
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*

# ---- 日志 ----
# release 里去掉 verbose/debug/info，保留 warn/error
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
}

# release 面向 API 26+（minSdk 26），收紧 R8 对旧版本分支的判断
-assumevalues class android.os.Build$VERSION {
    public static final int SDK_INT return 26..36;
}

# ---- 无害告警 ----
-dontnote okhttp3.**
-dontnote kotlinx.coroutines.**
