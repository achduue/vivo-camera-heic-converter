package de.robv.android.xposed;
public class XposedHelpers {
  public static XC_MethodHook.Unhook findAndHookMethod(String cls, ClassLoader cl, String m, Object... args) { return null; }
  public static XC_MethodHook.Unhook findAndHookMethod(Class<?> cls, String m, Object... args) { return null; }
  public static Class<?> findClass(String name, ClassLoader cl) { return null; }
  public static Object getObjectField(Object obj, String name) { return null; }
  public static Object getStaticObjectField(Class<?> cls, String name) { return null; }
  public static void setBooleanField(Object obj, String name, boolean v) {}
  public static Object callMethod(Object obj, String name, Object... args) { return null; }
}
