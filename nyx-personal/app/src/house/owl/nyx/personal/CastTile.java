package house.owl.nyx.personal;

import android.app.PendingIntent;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Cast in the quick settings, for when the app with the music is on the screen. */
public final class CastTile extends TileService {
    @Override
    public void onStartListening() {
        Tile t = getQsTile();
        if (t == null) return;
        Cast.Room r = Cast.room;
        t.setState(r != null ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setSubtitle(r != null ? r.name() : null);
        t.updateTile();
    }

    @Override
    public void onClick() {
        startActivityAndCollapse(PendingIntent.getActivity(this, 7, new Intent(this, CastActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE));
    }
}
