package house.owl.nyxprobe;

import android.app.KeyguardManager;
import android.app.assist.AssistContent;
import android.app.assist.AssistStructure;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

public final class ProbeSessionService extends VoiceInteractionSessionService {
    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new Session(this);
    }

    /** The small panel over whatever app is open. */
    static final class Session extends VoiceInteractionSession implements Panel.Host {
        private Panel panel;
        private long shownAt;

        Session(Context c) {
            super(c);
        }

        @Override
        public View onCreateContentView() {
            getWindow().getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            getWindow().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            panel = new Panel(getContext(), this);
            FrameLayout f = new FrameLayout(getContext());
            f.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            return f;
        }

        @Override
        public void onShow(Bundle args, int showFlags) {
            super.onShow(args, showFlags);
            shownAt = SystemClock.elapsedRealtime();
            boolean locked = getContext().getSystemService(KeyguardManager.class).isKeyguardLocked();
            Log0.put(getContext(), 1, "panel shown over an app", "locked", locked, "flags", showFlags);
            String say = args == null ? null : args.getString("say");
            if (say == null) panel.start(shownAt);
            else panel.heard(say);
        }

        /** Whether the phone shares what is on screen: only that it did, never what it said. */
        @Override
        public void onHandleAssist(AssistState state) {
            AssistStructure s = state.getAssistStructure();
            AssistContent c = state.getAssistContent();
            Log0.put(getContext(), 1, "screen text", "shared", s != null, "windows", s == null ? 0 : s.getWindowNodeCount(),
                    "has_link", c != null && c.getWebUri() != null);
        }

        @Override
        public void onHandleScreenshot(Bitmap b) {
            Log0.put(getContext(), 1, "screenshot", "shared", b != null);
        }

        @Override
        public void onComputeInsets(Insets out) {
            super.onComputeInsets(out);
            if (panel == null) return;
            // the app behind keeps its touches outside the panel
            out.contentInsets.top = panel.getTop();
            out.touchableInsets = Insets.TOUCHABLE_INSETS_CONTENT;
        }

        @Override
        public void onHide() {
            panel.stop();
            super.onHide();
        }

        @Override
        public void open(Intent i) {
            // an ordinary task, not the assistant's own: navigation has to stay when the panel goes
            getContext().startActivity(i);
            hide();
        }

        @Override
        public void dismiss() {
            hide();
        }
    }
}
