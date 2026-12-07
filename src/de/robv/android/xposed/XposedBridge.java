package de.robv.android.xposed;
public class XposedBridge {
  public static void log(String text) {}
  public static void log(Throwable t) {}
  public static java.util.Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> c, XC_MethodHook h) { return null; }
}
