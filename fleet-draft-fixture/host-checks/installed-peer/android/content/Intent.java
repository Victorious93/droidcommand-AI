package android.content;
public final class Intent {
    private final String action;
    private ComponentName component;
    public Intent(String action) { this.action = action; }
    public Intent setComponent(ComponentName name) { component = name; return this; }
    public ComponentName getComponent() { return component; }
    public String getAction() { return action; }
}
