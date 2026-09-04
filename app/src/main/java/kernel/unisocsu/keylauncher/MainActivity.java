package kernel.unisocsu.keylauncher;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Home screen (launcher) built with the pure Android framework.
 *
 * Features:
 *  - Grid of every installed application (tap to open, long-press to uninstall)
 *  - Widget hosting via {@link AppWidgetHost} (widgets persist across restarts)
 *  - Big clock + date header
 */
public class MainActivity extends Activity {

    private static final int APPWIDGET_HOST_ID = 0x534D; // "SM"
    private static final int REQUEST_PICK_APPWIDGET = 1;
    private static final int REQUEST_BIND_APPWIDGET = 2;

    private static final String PREFS_NAME = "home_screen";
    private static final String KEY_WIDGET_IDS = "widget_ids";

    private AppWidgetManager mAppWidgetManager;
    private AppWidgetHost mAppWidgetHost;

    private LinearLayout mWidgetContainer;
    private View mWidgetPlaceholder;
    private ScrollView mWidgetScroll;
    private GridView mAppGrid;

    private final List<AppInfo> mApps = new ArrayList<>();
    private AppsAdapter mAppsAdapter;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private boolean mWidgetsRestored;
    private int mPickedWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
    private int mPendingBindWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mAppWidgetManager = AppWidgetManager.getInstance(this);
        mAppWidgetHost = new AppWidgetHost(this, APPWIDGET_HOST_ID);

        mWidgetContainer = findViewById(R.id.widget_container);
        mWidgetPlaceholder = findViewById(R.id.widget_placeholder);
        mWidgetScroll = findViewById(R.id.widget_scroll);
        mAppGrid = findViewById(R.id.app_grid);

        mAppsAdapter = new AppsAdapter();
        mAppGrid.setAdapter(mAppsAdapter);

        mAppGrid.setOnItemClickListener((parent, view, position, id) ->
                launchApp(mAppsAdapter.getItem(position)));
        mAppGrid.setOnItemLongClickListener((parent, view, position, id) -> {
            confirmUninstall(mAppsAdapter.getItem(position));
            return true;
        });

        mWidgetPlaceholder.setOnClickListener(v -> pickWidget());
        findViewById(R.id.btn_add_widget).setOnClickListener(v -> pickWidget());

        loadApps();
    }

    @Override
    protected void onStart() {
        super.onStart();
        mAppWidgetHost.startListening();
        if (!mWidgetsRestored) {
            restoreWidgets();
            mWidgetsRestored = true;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Refresh the grid after installs/uninstalls.
        loadApps();
    }

    @Override
    protected void onStop() {
        super.onStop();
        mAppWidgetHost.stopListening();
    }

    /** Pressing Back sends the user to the system home instead of closing the launcher. */
    @Override
    public void onBackPressed() {
        moveTaskToBack(true);
    }

    // ---------------------------------------------------------------------
    // Widget hosting
    // ---------------------------------------------------------------------

    private void pickWidget() {
        int appWidgetId = mAppWidgetHost.allocateAppWidgetId();
        mPickedWidgetId = appWidgetId;

        Intent pick = new Intent(AppWidgetManager.ACTION_APPWIDGET_PICK);
        pick.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId);
        try {
            startActivityForResult(pick, REQUEST_PICK_APPWIDGET);
        } catch (Exception e) {
            mAppWidgetHost.deleteAppWidgetId(appWidgetId);
            mPickedWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
            Toast.makeText(this, R.string.no_widgets, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_PICK_APPWIDGET) {
            if (resultCode == RESULT_OK && data != null) {
                int widgetId = data.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,
                        AppWidgetManager.INVALID_APPWIDGET_ID);
                AppWidgetProviderInfo info = data.getParcelableExtra(
                        AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_INFO);
                if (info == null) {
                    info = mAppWidgetManager.getAppWidgetInfo(widgetId);
                }
                if (info == null) {
                    mAppWidgetHost.deleteAppWidgetId(widgetId);
                    return;
                }
                if (mAppWidgetManager.bindAppWidgetIdIfAllowed(widgetId, info)) {
                    addWidgetView(widgetId, info, true);
                } else {
                    // Ask the user to allow binding (needed when we are not the default home app).
                    mPendingBindWidgetId = widgetId;
                    Intent bind = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND);
                    bind.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
                    bind.putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider);
                    try {
                        startActivityForResult(bind, REQUEST_BIND_APPWIDGET);
                    } catch (Exception e) {
                        mAppWidgetHost.deleteAppWidgetId(widgetId);
                        mPendingBindWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
                    }
                }
            } else if (mPickedWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                mAppWidgetHost.deleteAppWidgetId(mPickedWidgetId);
            }
            mPickedWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;

        } else if (requestCode == REQUEST_BIND_APPWIDGET) {
            if (mPendingBindWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                if (resultCode == RESULT_OK) {
                    AppWidgetProviderInfo info = mAppWidgetManager.getAppWidgetInfo(mPendingBindWidgetId);
                    if (info != null) {
                        addWidgetView(mPendingBindWidgetId, info, true);
                    } else {
                        mAppWidgetHost.deleteAppWidgetId(mPendingBindWidgetId);
                    }
                } else {
                    mAppWidgetHost.deleteAppWidgetId(mPendingBindWidgetId);
                }
                mPendingBindWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;
            }
        }
    }

    private void addWidgetView(int appWidgetId, AppWidgetProviderInfo info, boolean saveId) {
        AppWidgetHostView hostView = mAppWidgetHost.createView(this, appWidgetId, info);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int width = Math.round(info.minWidth * dm.density);
        int height = Math.round(info.minHeight * dm.density);
        int maxWidth = dm.widthPixels - Math.round(2 * 16 * dm.density);
        width = Math.min(width, maxWidth);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = Math.round(8 * dm.density);
        hostView.setLayoutParams(lp);

        hostView.setOnLongClickListener(v -> {
            confirmRemoveWidget(hostView, appWidgetId);
            return true;
        });

        mWidgetContainer.addView(hostView);
        if (saveId) {
            saveWidgetId(appWidgetId);
        }
        updatePlaceholder();
    }

    private void confirmRemoveWidget(final AppWidgetHostView hostView, final int appWidgetId) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.remove_widget_title)
                .setMessage(R.string.remove_widget_message)
                .setPositiveButton(R.string.remove, (dialog, which) -> {
                    mWidgetContainer.removeView(hostView);
                    mAppWidgetHost.deleteAppWidgetId(appWidgetId);
                    removeWidgetId(appWidgetId);
                    updatePlaceholder();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void restoreWidgets() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        Set<String> ids = prefs.getStringSet(KEY_WIDGET_IDS, new HashSet<String>());
        for (String s : ids) {
            try {
                int appWidgetId = Integer.parseInt(s);
                AppWidgetProviderInfo info = mAppWidgetManager.getAppWidgetInfo(appWidgetId);
                if (info == null) {
                    // Widget provider no longer installed — drop the stale id.
                    mAppWidgetHost.deleteAppWidgetId(appWidgetId);
                } else {
                    addWidgetView(appWidgetId, info, false);
                }
            } catch (NumberFormatException ignored) {
                // Ignore corrupt entries.
            }
        }
        updatePlaceholder();
    }

    private void saveWidgetId(int appWidgetId) {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        Set<String> ids = new HashSet<>(prefs.getStringSet(KEY_WIDGET_IDS, new HashSet<String>()));
        ids.add(String.valueOf(appWidgetId));
        prefs.edit().putStringSet(KEY_WIDGET_IDS, ids).apply();
    }

    private void removeWidgetId(int appWidgetId) {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        Set<String> ids = new HashSet<>(prefs.getStringSet(KEY_WIDGET_IDS, new HashSet<String>()));
        ids.remove(String.valueOf(appWidgetId));
        prefs.edit().putStringSet(KEY_WIDGET_IDS, ids).apply();
    }

    private void updatePlaceholder() {
        boolean empty = mWidgetContainer.getChildCount() == 0;
        mWidgetPlaceholder.setVisibility(empty ? View.VISIBLE : View.GONE);

        // Compact when empty; capped so the app grid always stays usable.
        ViewGroup.LayoutParams lp = mWidgetScroll.getLayoutParams();
        lp.height = empty
                ? ViewGroup.LayoutParams.WRAP_CONTENT
                : (int) (getResources().getDisplayMetrics().heightPixels * 0.40f);
        mWidgetScroll.setLayoutParams(lp);
    }

    // ---------------------------------------------------------------------
    // Application grid
    // ---------------------------------------------------------------------

    private void loadApps() {
        new Thread(() -> {
            final List<AppInfo> apps = queryApps();
            mHandler.post(() -> {
                mApps.clear();
                mApps.addAll(apps);
                mAppsAdapter.notifyDataSetChanged();
            });
        }).start();
    }

    @SuppressWarnings("deprecation")
    private List<AppInfo> queryApps() {
        List<AppInfo> result = new ArrayList<>();
        PackageManager pm = getPackageManager();
        String selfPackage = getPackageName();
        Collator collator = Collator.getInstance();

        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolveInfos = pm.queryIntentActivities(mainIntent, 0);

        for (ResolveInfo ri : resolveInfos) {
            if (ri.activityInfo == null) {
                continue;
            }
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(selfPackage)) {
                continue; // hide the launcher itself
            }
            Drawable icon = ri.loadIcon(pm);
            if (icon == null) {
                icon = getResources().getDrawable(android.R.drawable.sym_def_app_icon);
            }
            String label = ri.loadLabel(pm).toString();
            ComponentName component = new ComponentName(pkg, ri.activityInfo.name);
            result.add(new AppInfo(label, pkg, component, icon));
        }

        Collections.sort(result, (a, b) -> collator.compare(a.label, b.label));
        return result;
    }

    private void launchApp(AppInfo app) {
        Intent launch = new Intent(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LAUNCHER);
        launch.setComponent(app.component);
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(launch);
        } catch (Exception e) {
            Toast.makeText(this, R.string.cannot_open_app, Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmUninstall(final AppInfo app) {
        new AlertDialog.Builder(this)
                .setTitle(app.label)
                .setMessage(R.string.uninstall_message)
                .setPositiveButton(R.string.uninstall, (dialog, which) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_DELETE,
                                Uri.parse("package:" + app.packageName)));
                    } catch (Exception ignored) {
                        // Ignore — some devices block uninstall intents.
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---------------------------------------------------------------------
    // Adapter
    // ---------------------------------------------------------------------

    private class AppsAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return mApps.size();
        }

        @Override
        public AppInfo getItem(int position) {
            return mApps.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            if (view == null) {
                view = getLayoutInflater().inflate(R.layout.item_app, parent, false);
            }
            AppInfo app = getItem(position);
            ((ImageView) view.findViewById(R.id.app_icon)).setImageDrawable(app.icon);
            ((TextView) view.findViewById(R.id.app_label)).setText(app.label);
            return view;
        }
    }
}