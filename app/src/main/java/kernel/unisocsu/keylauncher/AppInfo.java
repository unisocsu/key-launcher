package kernel.unisocsu.keylauncher;

import android.content.ComponentName;
import android.graphics.drawable.Drawable;

/** A single application shown on the home screen grid. */
public class AppInfo {

    public final String label;
    public final String packageName;
    public final ComponentName component;
    public final Drawable icon;

    public AppInfo(String label, String packageName, ComponentName component, Drawable icon) {
        this.label = label;
        this.packageName = packageName;
        this.component = component;
        this.icon = icon;
    }
}