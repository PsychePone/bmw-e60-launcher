package pl.grabiec.e60launcher.mapdisplay;

import android.content.res.Configuration;
import android.os.LocaleList;

/**
 * Jednorazowa zmiana języka systemu (Piotr, 19.11.2026: system i Mapy po polsku, docs/09 punkt 8d).
 * Uruchamiana z APK launchera przez app_process jako root / shell (jak MapHelper), bo zwykła aplikacja
 * nie ma CHANGE_CONFIGURATION. Zmiana trwała (jak wybór w Ustawieniach › Języki), bez restartu radia:
 *   adb shell "CLASSPATH=$(pm path pl.grabiec.e60launcher | cut -d: -f2) app_process /system/bin \
 *     pl.grabiec.e60launcher.mapdisplay.LocaleSet pl-PL"
 */
public final class LocaleSet {
    public static void main(String[] args) throws Exception {
        String tags = args.length > 0 ? args[0] : "pl-PL";
        Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Configuration c = (Configuration) am.getClass().getMethod("getConfiguration").invoke(am);
        System.out.println("było: " + c.getLocales().toLanguageTags());
        c.setLocales(LocaleList.forLanguageTags(tags));
        Configuration.class.getField("userSetLocale").setBoolean(c, true);
        am.getClass().getMethod("updatePersistentConfiguration", Configuration.class).invoke(am, c);
        Configuration now = (Configuration) am.getClass().getMethod("getConfiguration").invoke(am);
        System.out.println("jest: " + now.getLocales().toLanguageTags());
    }
}
