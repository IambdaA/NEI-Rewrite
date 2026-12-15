package codechicken.nei.client;

/**
 * The transparent background of the PNG icon dump. The window's frame has no usable alpha (the world is drawn behind the
 * screen, and the screenshot is read back opaque), so each screenful of icons is drawn twice: once on black and once on
 * white. Where an icon pixel covers a fraction a of the background, black shows {@code colour * a} and white shows
 * {@code colour * a + 255 * (1 - a)}, so the difference gives a and black gives the colour.
 */
public final class IconMatte {

    private IconMatte() {}

    /** The ARGB pixel drawn over black and over white (alpha of both ignored) as one ARGB pixel with its own alpha. */
    public static int unmatte(int overBlack, int overWhite) {
        final int rb = overBlack >> 16 & 0xFF, gb = overBlack >> 8 & 0xFF, bb = overBlack & 0xFF;
        final int rw = overWhite >> 16 & 0xFF, gw = overWhite >> 8 & 0xFF, bw = overWhite & 0xFF;
        final int diff = Math.round(((rw - rb) + (gw - gb) + (bw - bb)) / 3f);
        final int a = Math.max(0, Math.min(255, 255 - diff));
        if (a == 0) return 0;
        return a << 24 | colour(rb, a) << 16 | colour(gb, a) << 8 | colour(bb, a);
    }

    private static int colour(int overBlack, int alpha) {
        return Math.min(255, Math.round(overBlack * 255f / alpha));
    }
}
