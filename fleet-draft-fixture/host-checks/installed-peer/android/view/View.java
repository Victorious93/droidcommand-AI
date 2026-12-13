package android.view;
/** Host API double only. */
public class View {
    public static final int ACCESSIBILITY_LIVE_REGION_POLITE = 1;
    public interface OnClickListener { void onClick(View view); }
    private OnClickListener listener;
    private boolean enabled = true;
    public void setOnClickListener(OnClickListener action) { listener = action; }
    public void setEnabled(boolean value) { enabled = value; }
    public boolean isEnabled() { return enabled; }
    public void setSaveEnabled(boolean value) {}
    public void setAccessibilityLiveRegion(int mode) {}
    public boolean performClick() {
        if (!enabled || listener == null) return false;
        listener.onClick(this);
        return true;
    }
}
