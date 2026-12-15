package codechicken.nei.unittest;

import java.util.List;

import codechicken.nei.item.ZoomMath;

/** Where the zoomed item is drawn, how the zoom grows, and cropping and wrapping of text. */
final class ZoomMathTest {

    /** A 854 wide screen with a 176 wide window: 339 pixels free on each side. */
    private static final int SCREEN_W = 854;
    private static final int SCREEN_H = 480;
    private static final int XSIZE = 176;

    private ZoomMathTest() {}

    static void run(Check c) {
        placement(c);
        zoomSteps(c);
        cropping(c);
        wrapping(c);
    }

    private static void placement(Check c) {
        final ZoomMath.Placement left = ZoomMath.place(SCREEN_W, SCREEN_H, XSIZE, 0, 100, false);
        c.isTrue("place: drawn when there is room", left != null);
        c.eq("place: 339 free pixels on each side", 339, left.availableWidth);
        c.eq("place: the smallest zoom is 2 slots", 2, left.scale);
        c.eq("place: 32 pixels", 32f, left.size());
        c.eq("place: the mouse on the left, the item goes right", true, left.onRight);
        c.eq("place: x on the right side", 668.5f, left.x);
        c.eq("place: vertically centred", 224f, left.y);

        final ZoomMath.Placement right = ZoomMath.place(SCREEN_W, SCREEN_H, XSIZE, 0, 700, false);
        c.eq("place: the mouse on the right, the item goes left", false, right.onRight);
        c.eq("place: x on the left side", 153.5f, right.x);

        c.eq("place: mouse in the middle goes to the right", true,
                ZoomMath.place(SCREEN_W, SCREEN_H, XSIZE, 0, 400, false).onRight);
        c.eq("place: mouse in the middle, prefer left", false,
                ZoomMath.place(SCREEN_W, SCREEN_H, XSIZE, 0, 400, true).onRight);

        c.eq("place: a larger setting gives a larger zoom", 11, ZoomMath.place(SCREEN_W, SCREEN_H, XSIZE, 500, 700,
                false).scale);
        c.eq("place: no room for two slots gives nothing", null,
                ZoomMath.place(200, SCREEN_H, XSIZE, 0, 50, false));
        c.eq("place: a window as wide as the screen gives nothing", null,
                ZoomMath.place(XSIZE, SCREEN_H, XSIZE, 0, 50, false));
    }

    private static void zoomSteps(Check c) {
        final int in = ZoomMath.zoomIn(SCREEN_W, XSIZE, 0);
        c.eq("zoom in: one slot bigger", 3,
                ZoomMath.place(SCREEN_W, SCREEN_H, XSIZE, in, 700, false).scale);
        final int out = ZoomMath.zoomOut(SCREEN_W, XSIZE, in);
        c.eq("zoom out: back to two slots", 2, ZoomMath.place(SCREEN_W, SCREEN_H, XSIZE, out, 700, false).scale);
        c.eq("zoom in: stops at the maximum", ZoomMath.MAX_ZOOM, ZoomMath.zoomIn(SCREEN_W, XSIZE, 1000));
        c.eq("zoom out: never below two slots", 2,
                ZoomMath.place(SCREEN_W, SCREEN_H, XSIZE, ZoomMath.zoomOut(SCREEN_W, XSIZE, 0), 700, false).scale);
        c.eq("zoom: no room, the setting is kept", 300, ZoomMath.zoomIn(XSIZE, XSIZE, 300));
        c.eq("zoom: no room, the setting is kept on zoom out", 300, ZoomMath.zoomOut(XSIZE, XSIZE, 300));
    }

    private static void cropping(Check c) {
        final java.util.function.ToIntFunction<String> six = s -> s.length() * 6;
        c.eq("crop: cut to the width", "Iron ", ZoomMath.crop("Iron Ingot", 30, six));
        c.eq("crop: a text that fits is kept", "abc", ZoomMath.crop("abc", 100, six));
        c.eq("crop: one character is the least", "a", ZoomMath.crop("abc", 0, six));
    }

    private static void wrapping(Check c) {
        final java.util.function.ToIntFunction<String> length = String::length;
        c.eq("wrap: words go on a line while they fit", List.of("the quick", "brown fox"),
                ZoomMath.wrap("the quick brown fox", 10, length));
        c.eq("wrap: a word wider than the line gets a line of its own",
                List.of("supercalifragilistic", "is ok"),
                ZoomMath.wrap("supercalifragilistic is ok", 5, length));
        c.eq("wrap: a short text is one line", List.of("one"), ZoomMath.wrap("one", 10, length));
        c.eq("wrap: an empty text has no lines", List.of(), ZoomMath.wrap("", 10, length));
    }
}
