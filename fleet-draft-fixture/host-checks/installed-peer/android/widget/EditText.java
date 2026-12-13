package android.widget;
import android.content.Context;
/** Host API double only. */
public class EditText extends TextView {
    public EditText(Context context) { super(context); setText(""); }
    public void setHint(CharSequence hint) {}
    public void setSingleLine(boolean value) {}
}
