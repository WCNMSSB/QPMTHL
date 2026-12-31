package android.app;
import android.content.Context;
import android.content.Intent;
public class Application extends Context {
    public Intent launched;
    public boolean refused;
    public void startActivity(Intent intent) {
        if (refused) throw new SecurityException("refused");
        launched=intent;
    }
}
