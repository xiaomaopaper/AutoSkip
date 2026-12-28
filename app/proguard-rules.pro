# Keep Shizuku UserService entry point (instantiated via reflection in remote process)
-keep class top.xjunz.automator.AutomatorConnection { *; }
-keep class top.xjunz.automator.IAutomatorConnection** { *; }
-keep class top.xjunz.automator.OnCheckResultListener** { *; }
-keep class top.xjunz.automator.model.** { *; }
-keep class top.xjunz.automator.engine.** { *; }

# Keep Rikka Refine / Hidden API stubs & Shizuku
-keep class dev.rikka.tools.refine.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class rikka.sui.** { *; }
-keep class moe.shizuku.** { *; }
-keep class android.app.UiAutomationHidden { *; }
-keep class android.app.UiAutomationConnection { *; }
-keep class android.app.IUiAutomationConnection** { *; }
-keep class android.content.pm.IPackageManager** { *; }

-dontwarn android.app.**
-dontwarn android.content.pm.**
-dontwarn android.hardware.input.**
-dontwarn rikka.shizuku.**
-dontwarn rikka.sui.**
-keep class com.itos.coui.** { *; }
-dontwarn com.itos.coui.**
