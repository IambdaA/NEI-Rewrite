package codechicken.nei.unittest;

import codechicken.nei.client.IconMatte;

/** The PNG icon dump's transparency: a pixel drawn over black and over white back to one pixel with alpha. */
final class IconMatteTest {

    private IconMatteTest() {}

    static void run(Check c) {
        c.eq("matte: nothing drawn is fully transparent", 0, IconMatte.unmatte(0xFF000000, 0xFFFFFFFF));
        c.eq("matte: an opaque pixel keeps its colour", 0xFF336699, IconMatte.unmatte(0xFF336699, 0xFF336699));
        c.eq("matte: opaque white", 0xFFFFFFFF, IconMatte.unmatte(0xFFFFFFFF, 0xFFFFFFFF));
        c.eq("matte: opaque black", 0xFF000000, IconMatte.unmatte(0xFF000000, 0xFF000000));
        // pure red at half cover: over black (128,0,0), over white (255,127,127)
        c.eq("matte: half-covered red", 0x80FF0000, IconMatte.unmatte(0xFF800000, 0xFFFF7F7F));
        // grey 200 at a quarter cover: over black 50, over white 50 + 191 = 241; 8-bit rounding brings 200 back as 199
        c.eq("matte: quarter-covered grey", 0x40C7C7C7, IconMatte.unmatte(0xFF323232, 0xFFF1F1F1));
        c.eq("matte: the alpha of the inputs is ignored", 0xFF336699, IconMatte.unmatte(0x00336699, 0x12336699));
    }
}
