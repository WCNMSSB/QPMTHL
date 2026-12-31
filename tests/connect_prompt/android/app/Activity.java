package android.app;
import android.view.View;
public class Activity {
    public View content;
    @SuppressWarnings("unchecked")
    public <T extends View> T findViewById(int id) {
        assert id==android.R.id.content;
        return (T)content;
    }
}
