package android.content;
public record ComponentName(String packageName, String className) {
    public String getPackageName() { return packageName; }
    public String getClassName() { return className; }
}
