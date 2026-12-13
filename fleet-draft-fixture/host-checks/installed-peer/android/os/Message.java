package android.os;

public final class Message {
    private Bundle data;
    public int what;
    public int arg1;
    public int sendingUid = -1;
    public Messenger replyTo;
    public static Message obtain(Handler ignored, int what) {
        var message = new Message();
        message.what = what;
        return message;
    }
    public void setData(Bundle data) { this.data = data; }
    public Bundle peekData() { return data; }
}
