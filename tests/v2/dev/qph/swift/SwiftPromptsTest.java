package dev.qph.swift;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Handler;
import android.view.LayoutInflater;
import android.widget.Toast;

public final class SwiftPromptsTest {
    private static final String TEXT="体感追踪器已断开连接";
    private static Toast show(int icon,Bitmap bitmap) {
        Toast.last=null;
        Platform.showSwiftPrompt(TEXT,icon,bitmap);
        assert !Handler.idle() && Toast.last==null;
        Handler.dispatch();
        return Toast.last;
    }
    public static void main(String[] args) {
        Platform.showSwiftPrompt(TEXT,0,null);
        Application context=new Application(null);
        Platform.init(context);
        for (String msg:new String[]{null,"","  "}) Platform.showSwiftPrompt(msg,0,null);
        assert Handler.idle() && Toast.attempts==0;
        Toast normal=show(42,null);
        assert TEXT.equals(normal.content.text) && normal.y==87 && normal.content.icon.id==42;
        Bitmap b=new Bitmap();
        assert ((BitmapDrawable)show(42,b).content.icon).bitmap==b;
        Platform.showSwiftPrompt(TEXT,0,b);
        b.recycle();
        Handler.dispatch();
        assert Toast.last.content.icon==null && TEXT.equals(Toast.last.content.text);
        assert show(42,b).content.icon.id==42;
        assert show(-1,null).content.icon==null;
        LayoutInflater.missing=true;
        assert TEXT.equals(show(0,null).fallback);
        LayoutInflater.missing=false;
        context.resources.missing=true;
        assert TEXT.equals(show(0,null).fallback);
        context.resources.missing=false;
        Toast.denied=true;
        int before=Toast.attempts;
        assert show(0,null)==null && Toast.attempts==before+2 && Handler.idle();
        System.out.println("PASS Swift OSUI prompt dispatch, message, icons, recycled bitmap, missing resources and denial");
    }
}
