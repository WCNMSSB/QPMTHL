package dev.qph.swift;

import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import com.pvr.swift.profile.SwiftV2Event;
import com.pvr.swift.sdk.SwiftAdapter;

/** No XR runtime or hardware: exercise the production presenter with synthetic inputs. */
public final class PreviewFloorTest {
    static final class Floor implements PreviewFloor.Source {
        int reads;
        long generation,delay;
        boolean reset;
        float level;
        public long readFloor(float[] height) {
            reads++;
            height[0]=level;
            SystemClock.time+=delay;
            return reset ? ++generation : generation;
        }
    }
    static final float[] sample=new float[1];
    static void window(int resource,String warning) {
        Floor floor=new Floor();
        TextView label=new TextView();
        View player=new View();
        SwiftV2Event event=new SwiftV2Event();
        label.setText("wear");
        Platform.previewTips(player,label,resource,event);
        assert Float.isNaN(Platform.previewDifference(player));
        SwiftAdapter.feet=0;
        PreviewFloor.refresh(player,floor,sample);
        assert SwiftAdapter.feet==0 && label.text.equals("wear") && event.count==0;
        floor.generation=2;
        floor.level=-1.5f;
        for (float missing:new float[]{-10f,Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,Float.MAX_VALUE}) {
            SwiftAdapter.foot=missing;
            PreviewFloor.refresh(player,floor,sample);
            assert label.text.equals("wear") && event.count==0;
        }
        SwiftAdapter.foot=-1.375f;
        SwiftAdapter.unavailable=true;
        PreviewFloor.refresh(player,floor,sample);
        SwiftAdapter.unavailable=false;
        floor.reset=true; // recenter between SDK and XR reads
        PreviewFloor.refresh(player,floor,sample);
        floor.reset=false;
        floor.delay=40;
        PreviewFloor.refresh(player,floor,sample);
        floor.delay=0;
        label.attached=false;
        PreviewFloor.refresh(player,floor,sample);
        label.attached=true;
        PreviewFloor.refresh(new View(),floor,sample);
        assert label.text.equals("wear") && event.count==0;
        PreviewFloor.refresh(player,floor,sample);
        assert label.text.equals(warning) && event.cm==12.5f && event.abnormal==1 && event.count==1;
        for (float invalid:new float[]{Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY}) {
            floor.level=invalid;
            PreviewFloor.refresh(player,floor,sample);
            assert label.text.equals("wear");
            floor.level=-1.5f;
            PreviewFloor.refresh(player,floor,sample);
            assert label.text.equals(warning);
        }
        PreviewFloor.refresh(player,null,sample); // pause
        assert label.text.equals("wear");
        floor.level=0;
        for (float delta:new float[]{0f,0.1f,-0.1f,Math.nextDown(0.1f),Math.nextUp(-0.1f)}) {
            SwiftAdapter.foot=delta;
            PreviewFloor.refresh(player,floor,sample);
            assert label.text.equals("wear");
        }
        for (float delta:new float[]{Math.nextUp(0.1f),Math.nextDown(-0.1f)}) {
            SwiftAdapter.foot=delta;
            PreviewFloor.refresh(player,floor,sample);
            assert label.text.equals(warning);
        }
        assert event.count==1;
        floor.generation=0;
        PreviewFloor.refresh(player,floor,sample);
        assert label.text.equals("wear");
        floor.generation=6;
        SwiftV2Event reload=new SwiftV2Event();
        SwiftAdapter.foot=-0.0625f;
        Platform.previewTips(player,label,resource,reload);
        PreviewFloor.refresh(player,floor,sample);
        assert reload.count==1 && reload.abnormal==0 && reload.cm==-6.25f;
        Platform.resetPreviewTips(player);
        label.setText("mode one");
        SwiftAdapter.foot=0.25f;
        PreviewFloor.refresh(player,floor,sample);
        assert label.text.equals("mode one");
        SwiftV2Event denied=new SwiftV2Event();
        denied.denied=true;
        Platform.previewTips(player,label,resource,denied);
        PreviewFloor.refresh(player,floor,sample);
        PreviewFloor.refresh(player,floor,sample);
        assert denied.count==1 && label.text.equals(warning);
        Platform.previewPaused(player);
        Platform.resetPreviewTips(player);
    }
    public static void main(String[] args) {
        window(0x7f100148,"floor");
        window(0x7f100149,"floor or height");
        System.out.println("PASS stock floor tips: delayed sample, signed 10 cm boundary, invalid foot, recenter, pause, ownership and event");
    }
}
