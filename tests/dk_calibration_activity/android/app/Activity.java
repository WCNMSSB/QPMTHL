package android.app;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
public class Activity extends Context {
    public Intent intent;
    public int finishCalls;
    public View content;
    protected void onCreate(Bundle saved) {}
    protected void onResume() {}
    protected void onPause() {}
    protected void onDestroy() {}
    public void onBackPressed() {}
    public Intent getIntent() { return intent; }
    public Window getWindow() { return new Window(); }
    public void setContentView(View view) { content=view; }
    public void finish() { ++finishCalls; }
    public boolean isFinishing() { return finishCalls>0; }
}
