package ioniq6.cpclimate;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import hmgapi.client.HmgApi;
import ioniq6.cpclimate.dashboard.R;

import java.util.Collections;
import java.util.Map;

public final class DashboardWidget extends AppWidgetProvider {
    private static final String REFRESH = "ioniq6.cpclimate.dashboard.REFRESH";

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!REFRESH.equals(action) && !AppWidgetManager.ACTION_APPWIDGET_UPDATE.equals(action)) {
            super.onReceive(context, intent);
            return;
        }
        final Context app = context.getApplicationContext();
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                DashboardVehicle.Snapshot snapshot = new DashboardVehicle.Snapshot();
                EvData shared = DashboardMediaLink.snapshot(app);
                boolean complete = shared != null && shared.fields.containsKey("soc") && shared.fields.containsKey("aux");
                Map<String, String> readings;
                try { readings = HmgApi.connect().timeout(2400).vehicle(complete ? new String[]{"hv.conditioning_active", "conditioning.state"} : DashboardVehicle.PANEL); }
                catch (Exception unavailable) { readings = Collections.emptyMap(); }
                snapshot.readings = readings;
                if (shared != null && shared.fresh(android.os.SystemClock.elapsedRealtime())) snapshot.data = shared;
                RemoteViews views = new RemoteViews(app.getPackageName(), R.layout.dashboard_widget);
                views.setTextViewText(R.id.panel_battery, snapshot.soc());
                views.setTextViewText(R.id.panel_detail,
                        "12V " + snapshot.aux() + "\n"
                        + DashboardVehicle.conditioningLabel(readings));
                views.setOnClickPendingIntent(R.id.panel_open, PendingIntent.getActivity(app, 0,
                        new Intent(app, DashboardActivity.class), PendingIntent.FLAG_UPDATE_CURRENT));
                views.setOnClickPendingIntent(R.id.panel_refresh, PendingIntent.getBroadcast(app, 0,
                        new Intent(app, DashboardWidget.class).setAction(REFRESH), PendingIntent.FLAG_UPDATE_CURRENT));
                AppWidgetManager.getInstance(app).updateAppWidget(new ComponentName(app, DashboardWidget.class), views);
            } finally {
                pending.finish();
            }
        }, "EV6 panel").start();
    }
}
