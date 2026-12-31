package dev.qph.connect;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import androidx.constraintlayout.widget.ConstraintLayout;
import com.picovr.picostreamassistant.ui.ControllerRemindActivity;
import com.picoxr.streaming.deviceservice.ui.activity.StreamAuthorityActivity;
import com.picoxr.streaming.deviceservice.ui.activity.SwiftCalibratingTipsActivity;

/** Drive the real helper through View attachment and layout notifications. */
public final class PromptWindowTest {
    private static final class Window {
        final Activity activity;
        final ViewGroup content=new ViewGroup(),root=new ViewGroup();
        final View card=new View();
        Window(Activity value) {
            activity=value;activity.content=content;
            content.addView(root);root.addView(card);
        }
        void attach() { root.attach(true);card.attach(true); }
        void install() { PromptWindow.fitPrompt(activity); }
    }
    private static void near(float actual,double expected) {
        assert Float.isFinite(actual) && Math.abs(actual-expected)<.001 : actual+" != "+expected;
    }
    private static void bounds(Window window,double left,double top,double right,double bottom) {
        View card=window.card;
        near(card.getPivotX(),0);near(card.getPivotY(),0);
        near(card.getScaleX(),card.getScaleY());
        near(card.getLeft()+card.getTranslationX(),left);
        near(card.getTop()+card.getTranslationY(),top);
        near(card.getLeft()+card.getTranslationX()+card.getWidth()*card.getScaleX(),right);
        near(card.getTop()+card.getTranslationY()+card.getHeight()*card.getScaleY(),bottom);
        assert card.clickable && card.focusable && card.accessibility==1;
    }
    private static void alreadyLaidOut() {
        Window window=new Window(new ControllerRemindActivity());
        window.root.layout(0,0,1024,640);
        window.card.layout(272,200,752,440);
        window.attach();window.install();
        bounds(window,16,72,1008,568);
        assert window.card.getScaleX()>1;
        int transforms=window.card.transforms;
        window.install();window.install();
        assert window.root.layouts.size()==1 && window.card.layouts.size()==1;
        assert window.root.attachments.size()==1 && window.card.attachments.size()==1;
        assert window.card.transforms==transforms;
        window.root.layout(0,0,320,800);
        bounds(window,16,328,304,472);
        window.root.layout(0,0,800,320);
        bounds(window,112,16,688,304);
        window.card.layout(30,40,270,280);
        bounds(window,256,16,544,304);
    }
    private static void paddingAndDensity() {
        Window window=new Window(new SwiftCalibratingTipsActivity());
        window.root.resources.getDisplayMetrics().density=2;
        window.root.setPadding(20,40,60,80);
        window.root.layout(0,0,1000,700);window.card.layout(11,13,491,253);
        window.attach();window.install();
        bounds(window,52,116,908,544);
    }
    private static void delayedAndInvalidSizes() {
        Window window=new Window(new ControllerRemindActivity());
        window.install();
        window.root.layout(0,0,900,600);window.card.layout(10,20,490,260);
        assert window.card.transforms==0;
        window.attach();bounds(window,16,83,884,517);
        window.root.attach(false);window.card.attach(false);
        int transforms=window.card.transforms;
        window.root.layout(0,0,640,480);
        assert window.card.transforms==transforms;
        window.attach();bounds(window,16,88,624,392);
        transforms=window.card.transforms;
        window.root.layout(0,0,0,0);
        window.card.layout(0,0,0,0);
        assert window.card.transforms==transforms;
        window.root.layout(0,0,20,20);window.card.layout(0,0,480,240);
        assert window.card.transforms==transforms;
        window.root.resources.getDisplayMetrics().density=Float.NaN;
        window.root.layout(0,0,900,600);
        assert window.card.transforms==transforms;
        window.root.resources.getDisplayMetrics().density=Float.POSITIVE_INFINITY;
        window.root.layout(0,0,900,600);
        assert window.card.transforms==transforms;
        window.root.resources.getDisplayMetrics().density=1;
        window.root.layout(0,0,900,600);bounds(window,16,83,884,517);
    }
    private static ConstraintLayout authority(ViewGroup content) {
        ConstraintLayout card=new ConstraintLayout();
        card.setId(0x7f0901d5);
        card.setLayoutParams(new ViewGroup.LayoutParams(480,198));
        for (int id:new int[]{0x7f09025f,0x7f0900ad,0x7f0900ab,0x7f090058}) {
            View child=new View();child.setId(id);card.addView(child);
        }
        content.addView(card);
        return card;
    }
    private static void authorityRootCard() {
        Activity activity=new StreamAuthorityActivity();
        ViewGroup content=new ViewGroup();activity.content=content;
        ConstraintLayout card=authority(content);
        int[] originalClicks={0,0};
        card.getChildAt(2).setOnClickListener(v->++originalClicks[0]);
        card.getChildAt(3).setOnClickListener(v->++originalClicks[1]);
        ViewGroup.LayoutParams params=card.getLayoutParams();
        int[] originalLayouts={0};
        View.OnLayoutChangeListener original=(v,l,t,r,b,ol,ot,or,ob)->++originalLayouts[0];
        card.addOnLayoutChangeListener(original);
        content.layout(0,0,992,500);card.layout(256,151,736,349);
        content.attach(true);card.attach(true);
        int calls=card.layoutCalls;
        PromptWindow.fitPrompt(activity);
        near(card.getScaleX(),2);near(card.getScaleY(),2);
        near(card.getPivotX(),0);near(card.getPivotY(),0);
        near(card.getLeft()+card.getTranslationX(),16);
        near(card.getTop()+card.getTranslationY(),52);
        assert card.getLayoutParams()==params && params.width==480 && params.height==198;
        assert card.layoutCalls==calls && card.layouts.contains(original) && originalLayouts[0]==1;
        assert card.getChildAt(2).performClick() && card.getChildAt(3).performClick();
        assert originalClicks[0]==1 && originalClicks[1]==1;
        for (int i=0;i<4;i++) {
            View control=card.getChildAt(i);
            assert control.clickable && control.focusable && control.accessibility==1 && control.transforms==0;
        }
        PromptWindow.fitPrompt(activity);
        assert content.layouts.size()==1 && card.layouts.size()==2;
        content.layout(0,0,272,500);
        near(card.getScaleX(),.5);near(card.getScaleY(),.5);
        near(card.getLeft()+card.getTranslationX(),16);
        near(card.getTop()+card.getTranslationY(),200.5);
        assert card.layoutCalls==calls;
        card.layout(12,30,492,228);
        assert originalLayouts[0]==2 && card.getLayoutParams()==params;
        assert card.getChildAt(2).performClick() && card.getChildAt(3).performClick();
        assert originalClicks[0]==2 && originalClicks[1]==2;
        near(card.getLeft()+card.getTranslationX(),16);
        near(card.getTop()+card.getTranslationY(),200.5);

        // The auth Activity must reject the wrapper layout and changed card IDs.
        Window wrapper=new Window(new StreamAuthorityActivity());wrapper.install();
        assert wrapper.root.layouts.isEmpty();
        Activity changed=new StreamAuthorityActivity();ViewGroup other=new ViewGroup();changed.content=other;
        ConstraintLayout unknown=authority(other);unknown.getChildAt(3).setId(99);
        PromptWindow.fitPrompt(changed);
        assert other.layouts.isEmpty() && unknown.layouts.isEmpty();
        unknown.getChildAt(3).setId(0x7f090058);unknown.setLayoutParams(new ViewGroup.LayoutParams(-1,198));
        PromptWindow.fitPrompt(changed);
        assert other.layouts.isEmpty() && unknown.layouts.isEmpty();
    }
    private static void wrongStructure() {
        PromptWindow.fitPrompt(null);
        Window unknown=new Window(new Activity());
        unknown.attach();unknown.install();
        assert unknown.root.layouts.isEmpty() && unknown.card.layouts.isEmpty();
        Activity noContent=new ControllerRemindActivity();PromptWindow.fitPrompt(noContent);
        noContent.content=new View();PromptWindow.fitPrompt(noContent);
        ViewGroup empty=new ViewGroup();noContent.content=empty;PromptWindow.fitPrompt(noContent);
        empty.addView(new View());PromptWindow.fitPrompt(noContent);
        Window extraRoot=new Window(new ControllerRemindActivity());
        extraRoot.content.addView(new View());extraRoot.install();
        assert extraRoot.root.layouts.isEmpty();
        Window extraCard=new Window(new SwiftCalibratingTipsActivity());
        extraCard.root.addView(new View());extraCard.install();
        assert extraCard.root.layouts.isEmpty() && extraCard.card.transforms==0;
    }
    public static void main(String[] args) {
        alreadyLaidOut();paddingAndDensity();delayedAndInvalidSizes();authorityRootCard();wrongStructure();
        System.out.println("PASS original prompt cards fit attached windows, resize, padding and invalid layouts");
    }
}
