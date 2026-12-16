package deltazero.amarok.utils;

import org.junit.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class DialCodesTest {
    private static final String OLD = "android.provider.Telephony.SECRET_CODE";
    private static final String NEW = "android.telephony.action.SECRET_CODE";
    private static final String PREFIX = "android_secret_code://";

    @Test public void handlesBothBroadcastsAndPreservesLeadingZeroes() {
        assertEquals("001234", DialCodes.parse(NEW, PREFIX + "001234"));
        assertEquals("001234", DialCodes.parse(OLD, PREFIX + "001234"));
        assertEquals(DialCodes.AMAROK, DialCodes.parse(NEW, PREFIX + "262765"));
    }

    @Test public void rejectsUnexpectedIntents() {
        assertNull(DialCodes.parse(null, PREFIX + "123456"));
        assertNull(DialCodes.parse("android.intent.action.VIEW", PREFIX + "123456"));
        assertNull(DialCodes.parse(NEW, null));
        assertNull(DialCodes.parse(OLD, "tel:123456"));
        for (String suffix : new String[]{"/", "?q=1", "#", ":123", "@123456", "%31"}) {
            assertNull(DialCodes.parse(NEW, PREFIX + "123456" + suffix));
        }
    }

    @Test public void acceptsOnlyFourToTwelveAsciiDigits() {
        assertEquals("0012", DialCodes.parse(NEW, PREFIX + "0012"));
        assertEquals("01234", DialCodes.parse(OLD, PREFIX + "01234"));
        assertTrue(DialCodes.valid("123456"));
        assertTrue(DialCodes.valid("123456789012"));
        for (String invalid : new String[]{null, "", "123", "1234567890123", "12345a",
                " 123456", "１２３４５６", "*#*#123456#*#*", "123456\n"}) {
            assertFalse(DialCodes.valid(invalid));
        }
    }

    @Test public void matchesOnlyConfiguredAppsInTheHideList() {
        var tags = Map.of("one", "tag1", "two", "tag2");
        var hidden = Set.of("one", "unconfigured");
        assertEquals("one", DialCodes.findTarget("tag1", hidden, tags::get));
        assertNull(DialCodes.findTarget("tag2", hidden, tags::get));
        assertNull(DialCodes.findTarget("wrong", hidden, tags::get));
        assertNull(DialCodes.findTarget(null, hidden, tags::get));
        assertNull(DialCodes.findTarget("tag1", Set.of(), tags::get));
    }

    @Test public void suppressesDoubleDeliveryButAllowsAnotherAppAndLaterRetry() {
        DialCodes launches = new DialCodes();
        assertTrue(launches.shouldLaunch("one", OLD, 100));
        assertFalse(launches.shouldLaunch("one", NEW, 200));
        assertTrue(launches.shouldLaunch("one", OLD, 300));
        assertTrue(launches.shouldLaunch("one", OLD, 400));
        assertTrue(launches.shouldLaunch("one", NEW, 2000));
        assertTrue(launches.shouldLaunch("two", OLD, 2100));
        assertFalse(launches.shouldLaunch("two", NEW, 2200));
    }
}
