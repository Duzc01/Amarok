package deltazero.amarok.utils;

import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;

/** Rules shared by the editor and the two generations of Android dialer broadcasts. */
public final class DialCodes {
    public static final String AMAROK = "262765";
    private static final String PREFIX = "android_secret_code://";

    private String lastTarget;
    private String lastAction;
    private long lastLaunch;

    public static boolean valid(String code) {
        return code != null && code.matches("[0-9]{4,12}");
    }

    public static String parse(String action, String uri) {
        if (!"android.provider.Telephony.SECRET_CODE".equals(action)
                && !"android.telephony.action.SECRET_CODE".equals(action)) return null;
        if (uri == null || !uri.startsWith(PREFIX)) return null;
        String code = uri.substring(PREFIX.length());
        return valid(code) ? code : null;
    }

    public static String findTarget(String tag, Set<String> hidden, Function<String, String> tagFor) {
        if (tag == null) return null;
        for (String pkg : hidden) {
            if (tag.equals(tagFor.apply(pkg))) return pkg;
        }
        return null;
    }

    public static String findTargetByCode(
            String code, Map<String, String> tags, BiPredicate<String, String> matcher) {
        if (!valid(code) || tags == null || tags.isEmpty()) return null;
        for (Map.Entry<String, String> entry : tags.entrySet()) {
            if (matcher.test(code, entry.getValue())) return entry.getKey();
        }
        return null;
    }

    public static String findTargetByCode(String code, Map<String, String> tags) {
        return findTargetByCode(code, tags, DialCodeKey::matches);
    }

    // Some dialers deliver both actions for a single entry. Never retain the digits.
    public boolean shouldLaunch(String target, String action, long now) {
        // Suppress the companion action only. A new entry from the same dialer may be a retry.
        if (target.equals(lastTarget) && !action.equals(lastAction)
                && now >= lastLaunch && now - lastLaunch < 1500) {
            lastTarget = null;
            return false;
        }
        lastAction = action;
        lastTarget = target;
        lastLaunch = now;
        return true;
    }
}
