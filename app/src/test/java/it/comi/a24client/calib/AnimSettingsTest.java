package it.comi.a24client.calib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AnimSettingsTest {

    /** Exactly what sendAnimStatus() prints in Master.ino. */
    private static final String STATUS =
            "STATUS anim=type:2,every:10,angle:315,phase1:3000,phase2:3000,"
                    + "turnsmin:0,turnsmax:1,duration:7500,rampin:0,rampout:25,minspeed:25";

    @Test
    public void parsesTheMastersStatusLine() {
        AnimSettings s = AnimSettings.parse(STATUS);
        assertNotNull(s);
        assertEquals(2, s.type());
        assertEquals(10, s.every());
        assertEquals(315, s.get("angle", -1));
        assertEquals(7500, s.get("duration", -1));
        assertEquals(25, s.get("minspeed", -1));
        assertEquals(11, s.all().size());
        assertEquals("Giri, ogni 10 minuti", s.describe());
    }

    @Test
    public void parsesTheFirmwareDefaults() {
        AnimSettings s = AnimSettings.parse("STATUS anim=type:1,every:60,angle:315,phase1:3000,phase2:3000,"
                + "turnsmin:1,turnsmax:4,duration:20000,rampin:0,rampout:25,minspeed:15");
        assertNotNull(s);
        assertEquals("Spazzata, ogni ora", s.describe());
    }

    @Test
    public void ignoresOtherLines() {
        assertNull(AnimSettings.parse("OK ANIMCFG"));
        assertNull(AnimSettings.parse("STATUS uptime=123"));
        assertNull(AnimSettings.parse("POS 1 0.00,90.00"));
        assertNull(AnimSettings.parse(null));
        assertNull(AnimSettings.parse("STATUS anim=angle:315"));   // no type/every: not usable
    }

    @Test
    public void survivesAKeyItCannotRead() {
        AnimSettings s = AnimSettings.parse("STATUS anim=type:1,every:60,newkey:abc,angle:90");
        assertNotNull(s);
        assertEquals(1, s.type());
        assertEquals(90, s.get("angle", -1));
    }

    @Test
    public void buildsTheCommandForJustTheTwoKeys() {
        assertEquals("ANIMCFG=type=2,every=10", AnimSettings.command(2, 10));
        assertEquals("ANIMCFG=type=0,every=0", AnimSettings.command(0, 0));
        assertEquals("ANIMCFG=type=1,every=60", AnimSettings.command(1, 60));
    }

    @Test
    public void refusesValuesTheFirmwareWouldReject() {
        for (int[] bad : new int[][]{{3, 10}, {-1, 10}, {1, 721}, {1, -1}}) {
            try {
                AnimSettings.command(bad[0], bad[1]);
                org.junit.Assert.fail("accepted type=" + bad[0] + " every=" + bad[1]);
            } catch (IllegalArgumentException expected) {
                assertTrue(true);
            }
        }
        // the edges the firmware does accept
        assertEquals("ANIMCFG=type=2,every=720", AnimSettings.command(2, 720));
    }

    @Test
    public void namesMatchTheFirmwareMeanings() {
        assertEquals("Diretta", AnimSettings.typeName(AnimSettings.TYPE_DIRECT));
        assertEquals("Spazzata", AnimSettings.typeName(AnimSettings.TYPE_SWEEP));
        assertEquals("Giri", AnimSettings.typeName(AnimSettings.TYPE_SPIN));
        assertEquals("mai", AnimSettings.everyName(0));
        assertEquals("ogni minuto", AnimSettings.everyName(1));
        assertEquals("ogni 10 minuti", AnimSettings.everyName(10));
        assertEquals("ogni ora", AnimSettings.everyName(60));
        assertEquals("ogni 30 minuti", AnimSettings.everyName(30));
    }
}
