package dev.qph.swift;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import com.pvr.swift.view.MovieView;

/** Native Android still owns actual rendering. Check the inserted capture View's
 * ordering, property transfer, real-copy requirements and resource lifecycle.
 */
public final class CalibrationVideoTest {
    private static void close(float a,float b) { assert Math.abs(a-b)<.001f:a+" != "+b; }
    private static Canvas draw(View root,boolean hardware) { Canvas c=new Canvas(hardware);root.draw(c);return c; }
    public static void main(String[] args) {
        Context c=new Context();
        ViewGroup root=new ViewGroup(c);
        root.layout(10,20,810,620);root.setScaleX(2);root.setScaleY(2);root.setAlpha(.8f);
        root.setScrollX(3);root.setScrollY(4);
        MovieView movie=new MovieView(c);
        movie.layout(30,40,230,140);movie.setAlpha(.6f);movie.setScrollX(2);movie.setScrollY(3);
        root.addView(movie,new ViewGroup.LayoutParams(200,100));
        TextureView texture=new TextureView(c);
        texture.layout(5,6,105,66);texture.setTranslationX(7);texture.setTranslationY(8);
        texture.setScaleX(.5f);texture.setScaleY(.5f);texture.setAlpha(.5f);
        texture.setClipBounds(new Rect(1,2,90,50));
        FrameLayout.LayoutParams layout=new FrameLayout.LayoutParams(-1,-1);
        layout.gravity=17;layout.leftMargin=5;layout.topMargin=6;
        movie.addView(texture,layout);
        View cover=new View(c) { @Override protected void onDraw(Canvas canvas) { canvas.mark(99); } };
        movie.addView(cover,new FrameLayout.LayoutParams(10,10));
        CalibrationVideo.prepare(root);
        View mirror=movie.getChildAt(1);
        assert movie.getChildCount()==3 && movie.getChildAt(0)==texture && movie.getChildAt(2)==cover;
        assert texture.detached==0;
        FrameLayout.LayoutParams copy=(FrameLayout.LayoutParams)mirror.getLayoutParams();
        assert copy!=layout && copy.gravity==17 && copy.leftMargin==5 && copy.topMargin==6;
        Canvas software=draw(root,false);
        assert software.marks.size()==2 && software.marks.get(0).frame==17 && software.marks.get(1).frame==99;
        Canvas.Mark actual=software.marks.get(0);
        close(actual.x,84);close(actual.y,114);close(actual.alpha,.24f);
        close(actual.left,85);close(actual.top,116);close(actual.right,174);close(actual.bottom,164);
        Bitmap first=texture.last;
        Canvas hardware=draw(root,true);
        assert texture.hardwareDraws==1 && texture.copies==1 && hardware.marks.size()==1;
        texture.setPivotX(9);texture.setPivotY(10);texture.setRotation(11);texture.setRotationX(12);
        texture.setRotationY(13);texture.setCameraDistance(1400);texture.setElevation(15);texture.setTranslationZ(16);
        texture.setScrollX(1);texture.setScrollY(2);
        layout.height=55;layout.rightMargin=21;layout.bottomMargin=22;
        CalibrationVideo.prepare(root);
        assert movie.getChildCount()==3 && movie.getChildAt(1)==mirror;
        FrameLayout.LayoutParams changed=(FrameLayout.LayoutParams)mirror.getLayoutParams();
        assert changed!=copy && changed.height==55 && changed.rightMargin==21 && changed.bottomMargin==22;
        close(mirror.getPivotX(),9);close(mirror.getPivotY(),10);close(mirror.getRotation(),11);
        close(mirror.getRotationX(),12);close(mirror.getRotationY(),13);close(mirror.getCameraDistance(),1400);
        close(mirror.getElevation(),15);close(mirror.getTranslationZ(),16);
        assert mirror.getScrollX()==1 && mirror.getScrollY()==2;
        texture.frame=18;
        assert draw(root,false).marks.get(0).frame==18 && texture.last==first;
        texture.untouched=true;
        assert draw(root,false).marks.get(0).frame==0; // Failed copy cannot reuse frame 18.
        texture.untouched=false;texture.copy=false;
        assert draw(root,false).marks.size()==1;
        texture.copy=true;texture.available=false;
        int copies=texture.copies;
        assert draw(root,false).marks.size()==1 && texture.copies==copies;
        texture.available=true;texture.setVisibility(View.INVISIBLE);CalibrationVideo.prepare(root);
        assert draw(root,false).marks.size()==1 && texture.copies==copies;
        texture.setVisibility(View.VISIBLE);CalibrationVideo.prepare(root);texture.fails=true;
        assert draw(root,false).marks.size()==1 && first.recycled;
        texture.fails=false;texture.throwsMemory=true;
        assert draw(root,false).marks.size()==1;
        texture.throwsMemory=false;texture.layout(1,2,21,32);CalibrationVideo.prepare(root);
        assert draw(root,false).marks.get(0).frame==18 && texture.last.width==20 && texture.last.height==30;
        Bitmap resized=texture.last;
        movie.removeView(texture);CalibrationVideo.prepare(root);
        assert movie.getChildCount()==1 && movie.getChildAt(0)==cover && resized.recycled;
        movie.addView(texture,0,layout);CalibrationVideo.prepare(root);draw(root,false);
        Bitmap again=texture.last;
        CalibrationVideo.dispose(root);CalibrationVideo.dispose(root);
        assert again.recycled && movie.getChildCount()==2 && movie.getChildAt(0)==texture;
        assert texture.detached==1 && Bitmap.allocations==Bitmap.releases;
        FrameLayout foreign=new FrameLayout(c);TextureView untouched=new TextureView(c);
        foreign.addView(untouched,new FrameLayout.LayoutParams(-1,-1));CalibrationVideo.prepare(foreign);
        assert foreign.getChildCount()==1; // The pinned MovieView is the only insertion target.
        System.out.println("PASS real-video capture ordering, transforms, clip, alpha, hardware traversal, failures and cleanup");
    }
}
