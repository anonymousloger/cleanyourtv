package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * A translucent glass slab: soft sheen fill, bright top specular, crisp rim and a faint outer glow.
 * One instance floats over the grid and is moved with spring animations between tiles.
 */
public class GlassView extends View {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specular = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private float radius;
    /** Glow colour as 0xRRGGBB: white normally, a festival's accent (diya gold) while a festive skin is on. */
    private int glowRgb = 0xFFFFFF;
    /** Glow strength: the white glow stays faint, a coloured one needs more alpha to read as warm light. */
    private int glowAlpha = 0x30;
    /** glass_style rim or halo: no sheen and no fill, only the crisp rim (and, for halo, a lighter outer glow). */
    private boolean flat;
    private boolean halo;
    /** glass_style soft: the glass slab at its quietest, a hairline rim, a faint fill and barely any outer glow. */
    private boolean soft;
    /** The accent last set, so a change of style can shade it again. */
    private int accent;
    /** glass_style spotlight: no slab at all, a soft pool of light behind the tile that fades out past its edges. */
    private boolean spotlight;
    private final Paint spot = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Room around the tile for the glow, in px: 6dp for the slab's rings, more for the spotlight's falloff. */
    private float inset;
    static final float SPOT_INSET_DP = 34f;

    public GlassView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        radius = 20f * density;
        inset = 6f * density;
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(1.5f * density);
        rim.setColor(0xCCFFFFFF);
        glow.setStyle(Paint.Style.STROKE);
        // Cache the slab as a texture. The spring only changes translation, so the GPU can
        // move it without replaying clipPath and the glow on every frame. That path is
        // software-rendered on the MT5895 and is what makes the highlight crawl.
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    /** Tints the rim and the outer glow; 0 restores the plain white glass. */
    void setAccent(int argb) {
        accent = argb;
        if (argb == 0) {
            glowRgb = 0xFFFFFF;
            glowAlpha = soft ? 0x14 : 0x30;
            rim.setColor(soft ? 0x59FFFFFF : 0xCCFFFFFF);
        } else {
            glowRgb = argb & 0xFFFFFF;
            glowAlpha = soft ? 0x1F : 0x70;
            // The rim is the accent lifted towards white, so the edge still reads as glass, not paint.
            int r = (((glowRgb >> 16) & 0xFF) + 255 * 2) / 3, g = (((glowRgb >> 8) & 0xFF) + 255 * 2) / 3,
                    b = ((glowRgb & 0xFF) + 255 * 2) / 3;
            rim.setColor((soft ? 0x66000000 : 0xE6000000) | (r << 16) | (g << 8) | b);
        }
        shadeSpot();
        invalidate();
    }

    /** One of Config's GLASS_* styles. */
    void setStyle(String style) {
        flat = Config.GLASS_RIM.equals(style) || Config.GLASS_HALO.equals(style);
        halo = Config.GLASS_HALO.equals(style);
        soft = Config.GLASS_SOFT.equals(style);
        rim.setStrokeWidth((flat ? 2f : soft ? 0.75f : 1.5f) * density);
        spotlight = Config.GLASS_SPOTLIGHT.equals(style);
        inset = (spotlight ? SPOT_INSET_DP : 6f) * density;
        shadeSlab(getHeight());
        setAccent(accent);
        invalidate();
    }

    /** The slab's fill and top sheen for a view this tall; soft keeps both to a trace. */
    private void shadeSlab(int h) {
        if (h <= 0) return;
        fill.setShader(new LinearGradient(0, 0, 0, h, soft ? 0x1AFFFFFF : 0x3DFFFFFF, soft ? 0x08FFFFFF : 0x12FFFFFF,
                Shader.TileMode.CLAMP));
        specular.setShader(new LinearGradient(0, 0, 0, h * 0.45f, soft ? 0x1FFFFFFF : 0x66FFFFFF, 0x00FFFFFF,
                Shader.TileMode.CLAMP));
    }

    /** The room this view needs on every side of the zoomed tile, in px. */
    float inset() {
        return inset;
    }

    /** The spotlight's light: the accent (white without one), brightest behind the mark and gone at the view's edge. */
    private void shadeSpot() {
        if (!spotlight || getWidth() == 0) return;
        float r = getWidth() / 2f;
        spot.setShader(new RadialGradient(r, r, r,
                new int[]{0x61000000 | glowRgb, 0x30000000 | glowRgb, 0x0D000000 | glowRgb, glowRgb},
                new float[]{0f, 0.4f, 0.75f, 1f}, Shader.TileMode.CLAMP));
    }

    void setRadius(float px) {
        radius = px;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        shadeSlab(h);
        shadeSpot();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (spotlight) {
            // A circle of light squashed to the view's shape, so it is an oval as wide as the tile and its room.
            float r = getWidth() / 2f;
            canvas.save();
            canvas.scale(1f, getHeight() / (float) getWidth(), 0f, 0f);
            canvas.drawCircle(r, r, r, spot);
            canvas.restore();
            return;
        }
        float inset = 6f * density;   // room for the glow
        rect.set(inset, inset, getWidth() - inset, getHeight() - inset);

        // Outer glow: thin rings across the inset, each a little fainter, so it fades out smoothly. Three wide
        // strokes left visible bands once the glow took an app's colour at a stronger alpha. The hardware layer
        // caches the result, so the rings cost one draw, not one per frame of the spring.
        if (!flat || halo) {
            int rings = 12;
            float step = inset / rings;
            int alpha = flat ? glowAlpha / 2 : glowAlpha;
            glow.setStrokeWidth(step + 0.5f);
            for (int i = 0; i < rings; i++) {
                float o = step * (i + 0.5f);
                float t = 1f - (float) i / rings;
                glow.setColor(Math.round(alpha * t) << 24 | glowRgb);
                canvas.drawRoundRect(rect.left - o, rect.top - o, rect.right + o, rect.bottom + o, radius + o, radius + o, glow);
            }
        }
        if (flat) {
            canvas.drawRoundRect(rect, radius, radius, rim);
            return;
        }

        canvas.drawRoundRect(rect, radius, radius, fill);

        // Sheen across the top 45%: clipRect stays on the GPU (clipPath did not on the MT5895) and
        // the round rect under it keeps the top corners rounded with a flat bottom edge.
        canvas.save();
        canvas.clipRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.45f);
        canvas.drawRoundRect(rect, radius, radius, specular);
        canvas.restore();

        canvas.drawRoundRect(rect, radius, radius, rim);
    }
}
