package house.owl.nyx.personal;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.service.voice.VoiceInteractionSession;
import android.service.voice.VoiceInteractionSessionService;
import android.view.View;
import android.view.WindowManager;

public final class SessionService extends VoiceInteractionSessionService {
    @Override
    public VoiceInteractionSession onNewSession(Bundle args) {
        return new Session(this);
    }

    /** Small Nyx over whatever app is open, or over the lock screen. */
    static final class Session extends VoiceInteractionSession implements Panel.Host {
        private Panel panel;
        private String made;

        Session(Context c) {
            super(c);
        }

        private String stamp() {
            android.content.res.Configuration c = getContext().getResources().getConfiguration();
            return Comfort.stamp(getContext()) + (c.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) + " " + c.fontScale;
        }

        @Override
        public View onCreateContentView() {
            getWindow().getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            getWindow().getWindow().setDecorFitsSystemWindows(false);
            getWindow().getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            made = stamp();
            return panel = new Panel(Comfort.dress(getContext()), this);
        }

        @Override
        public void onPrepareShow(Bundle args, int flags) {
            super.onPrepareShow(args, flags);
            // the session's own window is enough; no activity of ours is needed
            setUiEnabled(true);
        }

        @Override
        public void onShow(Bundle args, int flags) {
            super.onShow(args, flags);
            if (!stamp().equals(made)) setContentView(onCreateContentView());      // your choices, or the phone's light or dark, since last time
            String words = args == null ? null : args.getString("words"), tell = args == null ? null : args.getString("tell");
            String how = args == null ? null : args.getString("how");
            if (tell != null) panel.told(tell);
            else if (Bar.TYPE.equals(how)) panel.type(SystemClock.elapsedRealtime());
            else if (Bar.FIND.equals(how)) panel.find(SystemClock.elapsedRealtime());
            else if (args != null && args.getBoolean("called")) panel.called(SystemClock.elapsedRealtime());
            else if (words == null) panel.start(SystemClock.elapsedRealtime());
            else panel.given(words);
        }

        @Override
        public void onComputeInsets(Insets out) {
            super.onComputeInsets(out);
            if (panel == null) return;
            // the app behind keeps its touches outside her
            out.contentInsets.top = panel.sheetTop();
            out.touchableInsets = Insets.TOUCHABLE_INSETS_CONTENT;
        }

        @Override
        public void onHide() {
            panel.stop();
            super.onHide();
        }

        @Override
        public void open(Intent i) {
            // an ordinary task, not the assistant's own: it has to stay when she goes
            getContext().startActivity(i);
            hide();
        }

        /** Not over the lock screen: the app shows more than she does. */
        @Override
        public boolean app() {
            return !getContext().getSystemService(android.app.KeyguardManager.class).isKeyguardLocked();
        }

        @Override
        public void dismiss() {
            hide();
        }

        @Override
        public void unlock(String words) {
            UnlockActivity.start(getContext(), words);
            hide();
        }

        @Override
        public void allow(String words, String[] permissions) {
            AllowActivity.start(getContext(), words, permissions);
            hide();
        }
    }
}
