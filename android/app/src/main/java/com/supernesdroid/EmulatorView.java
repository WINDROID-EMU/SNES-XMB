package com.supernesdroid;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

public class EmulatorView extends View {

    public interface MenuCallback {
        void onOpenXmbMenu();
    }

    public interface EditSelectionListener {
        void onGroupSelected(int groupIndex, String groupName, float scale);
    }

    private static final String PREFS_NAME = "vpad_layout";
    private static final int GRP_DPAD = 0;
    private static final int GRP_ABXY = 1;
    private static final int GRP_L = 2;
    private static final int GRP_R = 3;
    private static final int GRP_SELECT = 4;
    private static final int GRP_START = 5;
    private static final int GRP_COUNT = 6;
    private static final String[] GRP_NAMES = {"D-Pad", "ABXY", "L", "R", "Select", "Start"};

    private final float[] defaultCx = {0.135f, 0.865f, 0.085f, 0.915f, 0.43f, 0.57f};
    private final float[] defaultCy = {0.72f, 0.72f, 0.08f, 0.08f, 0.87f, 0.87f};
    private final float[] grpCx = new float[GRP_COUNT];
    private final float[] grpCy = new float[GRP_COUNT];
    private final float[] grpScale = new float[GRP_COUNT];

    private float padOpacity = 0.90f;
    private boolean editMode = false;
    private boolean snapToGrid = true;
    private int activeDragGroup = -1;
    private int selectedGroup = GRP_DPAD;
    private EditSelectionListener editSelectionListener;
    private float dragOffsetX = 0f;
    private float dragOffsetY = 0f;

    private final MenuCallback menuCallback;
    private Bitmap frontBitmap = Bitmap.createBitmap(256, 224, Bitmap.Config.RGB_565);
    private Bitmap backBitmap = Bitmap.createBitmap(256, 224, Bitmap.Config.RGB_565);
    private final Object frameLock = new Object();
    private int frameW = 256;
    private int frameH = 224;
    private int lastPadAlpha = -1;

    private boolean aspect43 = false;
    private boolean showFps = true;
    private boolean virtualPad = true;
    private int currentFps = 0;

    private int touchMask = 0;
    private int keyMask = 0;
    private int axisMask = 0;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrowPath = new Path();
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();

    private final Drawable svgL;
    private final Drawable svgR;
    private final Drawable svgDpadWell;
    private final Drawable svgDpadBody;
    private final Drawable svgAbxyWell;
    private final Drawable svgBtnA;
    private final Drawable svgBtnB;
    private final Drawable svgBtnX;
    private final Drawable svgBtnY;
    private final Drawable svgPill;

    public EmulatorView(Context context, MenuCallback menuCallback) {
        super(context);
        this.menuCallback = menuCallback;
        setFocusable(true);
        setFocusableInTouchMode(true);

        textPaint.setColor(Color.WHITE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setColor(0xFF38BDF8);

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1.5f);

        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(3f);
        boxPaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));

        svgL = context.getDrawable(R.drawable.snes_btn_l);
        svgR = context.getDrawable(R.drawable.snes_btn_r);
        svgDpadWell = context.getDrawable(R.drawable.snes_dpad_well);
        svgDpadBody = context.getDrawable(R.drawable.snes_dpad_body);
        svgAbxyWell = context.getDrawable(R.drawable.snes_abxy_well);
        svgBtnA = context.getDrawable(R.drawable.snes_btn_a);
        svgBtnB = context.getDrawable(R.drawable.snes_btn_b);
        svgBtnX = context.getDrawable(R.drawable.snes_btn_x);
        svgBtnY = context.getDrawable(R.drawable.snes_btn_y);
        svgPill = context.getDrawable(R.drawable.snes_btn_pill);

        loadLayout();
    }

    public void loadLayout() {
        SharedPreferences prefs = getContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        for (int i = 0; i < GRP_COUNT; i++) {
            grpCx[i] = prefs.getFloat("cx_" + i, defaultCx[i]);
            grpCy[i] = prefs.getFloat("cy_" + i, defaultCy[i]);
            grpScale[i] = prefs.getFloat("scale_" + i, 1.0f);
        }
        padOpacity = prefs.getFloat("opacity", 0.90f);
        snapToGrid = prefs.getBoolean("snap_grid", true);
        invalidate();
    }

    public void saveLayout() {
        SharedPreferences.Editor ed = getContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit();
        for (int i = 0; i < GRP_COUNT; i++) {
            ed.putFloat("cx_" + i, grpCx[i]);
            ed.putFloat("cy_" + i, grpCy[i]);
            ed.putFloat("scale_" + i, grpScale[i]);
        }
        ed.putFloat("opacity", padOpacity);
        ed.putBoolean("snap_grid", snapToGrid);
        ed.apply();
    }

    public void resetLayout() {
        for (int i = 0; i < GRP_COUNT; i++) {
            grpCx[i] = defaultCx[i];
            grpCy[i] = defaultCy[i];
            grpScale[i] = 1.0f;
        }
        padOpacity = 0.90f;
        notifyGroupSelected();
        invalidate();
    }

    public void setEditSelectionListener(EditSelectionListener listener) {
        this.editSelectionListener = listener;
    }

    public void setSelectedGroupScale(float scale) {
        if (selectedGroup >= 0 && selectedGroup < GRP_COUNT) {
            grpScale[selectedGroup] = Math.max(0.50f, Math.min(1.60f, scale));
            invalidate();
        }
    }

    public float getSelectedGroupScale() {
        return (selectedGroup >= 0 && selectedGroup < GRP_COUNT) ? grpScale[selectedGroup] : 1.0f;
    }

    public String getSelectedGroupName() {
        return (selectedGroup >= 0 && selectedGroup < GRP_COUNT) ? GRP_NAMES[selectedGroup] : "D-Pad";
    }

    private void notifyGroupSelected() {
        if (editSelectionListener != null && selectedGroup >= 0 && selectedGroup < GRP_COUNT) {
            editSelectionListener.onGroupSelected(selectedGroup, GRP_NAMES[selectedGroup], grpScale[selectedGroup]);
        }
    }

    public void setEditMode(boolean enabled) {
        this.editMode = enabled;
        this.activeDragGroup = -1;
        this.touchMask = 0;
        if (enabled) {
            if (selectedGroup < 0 || selectedGroup >= GRP_COUNT) selectedGroup = GRP_DPAD;
            notifyGroupSelected();
        }
        syncInput();
        invalidate();
    }

    public void setPadOpacity(float opacity) {
        this.padOpacity = Math.max(0.20f, Math.min(1.0f, opacity));
        invalidate();
    }

    public float getPadOpacity() {
        return padOpacity;
    }

    public void setSnapToGrid(boolean snap) {
        this.snapToGrid = snap;
        invalidate();
    }

    public boolean isSnapToGrid() {
        return snapToGrid;
    }

    public void setOptions(boolean aspect43, boolean showFps, boolean virtualPad) {
        this.aspect43 = aspect43;
        this.showFps = showFps;
        this.virtualPad = virtualPad;
        postInvalidate();
    }

    public void setNearestFilter(boolean nearest) {
        paint.setFilterBitmap(!nearest);
        postInvalidate();
    }

    public Bitmap acquireBackBitmap(int w, int h, boolean rgb565) {
        Bitmap.Config desired = rgb565 ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
        if (backBitmap.getWidth() != w || backBitmap.getHeight() != h || backBitmap.getConfig() != desired) {
            backBitmap = Bitmap.createBitmap(w, h, desired);
        }
        return backBitmap;
    }

    public void commitFrame(int w, int h, int fps) {
        if (w <= 0 || h <= 0) return;
        synchronized (frameLock) {
            Bitmap tmp = frontBitmap;
            frontBitmap = backBitmap;
            backBitmap = tmp;
            frameW = w;
            frameH = h;
            currentFps = fps;
        }
        postInvalidate();
    }

    public void updateFrame(int[] pixels, int w, int h, int fps) {
        if (w <= 0 || h <= 0) return;
        Bitmap dst = acquireBackBitmap(w, h, false);
        dst.setPixels(pixels, 0, w, 0, 0, w, h);
        commitFrame(w, h, fps);
    }

    private void syncInput() {
        SnesCore.nativeSetInput(0, touchMask | keyMask | axisMask);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0) return;

        canvas.drawColor(0xFF090B10);

        if (aspect43) {
            float targetW = vh * (4f / 3f);
            if (targetW > vw) {
                float targetH = vw * (3f / 4f);
                float top = (vh - targetH) * 0.5f;
                dstRect.set(0, top, vw, top + targetH);
            } else {
                float left = (vw - targetW) * 0.5f;
                dstRect.set(left, 0, left + targetW, vh);
            }
        } else {
            dstRect.set(0, 0, vw, vh);
        }

        synchronized (frameLock) {
            srcRect.set(0, 0, frameW, frameH);
            if (frontBitmap.getWidth() == frameW && frontBitmap.getHeight() == frameH) {
                canvas.drawBitmap(frontBitmap, srcRect, dstRect, paint);
            }
        }

        if (editMode) {
            drawEditorGrid(canvas, vw, vh);
        }

        if (showFps && !editMode) {
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setTextSize(vh * 0.030f);
            textPaint.setColor(0xCC38BDF8);
            canvas.drawText(currentFps + " FPS", 24f, vh * 0.055f, textPaint);
        }

        if (virtualPad || editMode) {
            drawSvgController(canvas, vw, vh);
        }
    }

    private void drawEditorGrid(Canvas canvas, int vw, int vh) {
        canvas.drawColor(0x66000000);
        float step = getGridStepPx();
        int col = 0;
        for (float x = 0f; x <= vw; x += step) {
            gridPaint.setColor((col % 4 == 0) ? 0x5538BDF8 : 0x22FFFFFF);
            canvas.drawLine(x, 0, x, vh, gridPaint);
            col++;
        }
        int row = 0;
        for (float y = 0f; y <= vh; y += step) {
            gridPaint.setColor((row % 4 == 0) ? 0x5538BDF8 : 0x22FFFFFF);
            canvas.drawLine(0, y, vw, y, gridPaint);
            row++;
        }
    }

    private float getGridStepPx() {
        return Math.max(24f, getResources().getDisplayMetrics().density * 24f);
    }

    private void applyPadAlpha(int alpha) {
        if (alpha == lastPadAlpha) return;
        lastPadAlpha = alpha;
        Drawable[] drawables = {
            svgL, svgR, svgDpadWell, svgDpadBody, svgAbxyWell,
            svgBtnA, svgBtnB, svgBtnX, svgBtnY, svgPill
        };
        for (Drawable d : drawables) {
            if (d != null) d.setAlpha(alpha);
        }
    }

    private void drawSvgController(Canvas canvas, int vw, int vh) {
        int alpha = Math.round(padOpacity * 255f);
        applyPadAlpha(alpha);

        float basePad = Math.min(vw * 0.25f, vh * 0.44f);
        float dpadSize = basePad * grpScale[GRP_DPAD];
        float abxySize = basePad * 1.04f * grpScale[GRP_ABXY];
        float lW = basePad * 0.76f * grpScale[GRP_L];
        float lH = lW * (56f / 160f);
        float rW = basePad * 0.76f * grpScale[GRP_R];
        float rH = rW * (56f / 160f);
        float selW = basePad * 0.42f * grpScale[GRP_SELECT];
        float selH = selW * (50f / 80f);
        float staW = basePad * 0.42f * grpScale[GRP_START];
        float staH = staW * (50f / 80f);

        float dpadCx = grpCx[GRP_DPAD] * vw;
        float dpadCy = grpCy[GRP_DPAD] * vh;
        float abxyCx = grpCx[GRP_ABXY] * vw;
        float abxyCy = grpCy[GRP_ABXY] * vh;
        float lCx = grpCx[GRP_L] * vw;
        float lCy = grpCy[GRP_L] * vh;
        float rCx = grpCx[GRP_R] * vw;
        float rCy = grpCy[GRP_R] * vh;
        float selCx = grpCx[GRP_SELECT] * vw;
        float selCy = grpCy[GRP_SELECT] * vh;
        float staCx = grpCx[GRP_START] * vw;
        float staCy = grpCy[GRP_START] * vh;

        drawShoulder(canvas, svgL, lCx - lW * 0.5f, lCy - lH * 0.5f, lW, lH, "L", (touchMask & SnesCore.BTN_L) != 0);
        drawShoulder(canvas, svgR, rCx - rW * 0.5f, rCy - rH * 0.5f, rW, rH, "R", (touchMask & SnesCore.BTN_R) != 0);
        drawDpadCluster(canvas, dpadCx, dpadCy, dpadSize);
        drawPillButton(canvas, selCx, selCy, selW, selH, "SELECT", (touchMask & SnesCore.BTN_SELECT) != 0);
        drawPillButton(canvas, staCx, staCy, staW, staH, "START", (touchMask & SnesCore.BTN_START) != 0);
        drawAbxyCluster(canvas, abxyCx, abxyCy, abxySize);

        if (editMode) {
            drawGroupBox(canvas, GRP_DPAD, dpadCx, dpadCy, dpadSize, dpadSize);
            drawGroupBox(canvas, GRP_ABXY, abxyCx, abxyCy, abxySize, abxySize);
            drawGroupBox(canvas, GRP_L, lCx, lCy, lW, lH);
            drawGroupBox(canvas, GRP_R, rCx, rCy, rW, rH);
            drawGroupBox(canvas, GRP_SELECT, selCx, selCy, selW, selH);
            drawGroupBox(canvas, GRP_START, staCx, staCy, staW, staH);
        }
    }

    private void drawGroupBox(Canvas canvas, int grp, float cx, float cy, float w, float h) {
        boxPaint.setColor((activeDragGroup == grp || selectedGroup == grp) ? 0xFF38BDF8 : 0x88FFFFFF);
        canvas.drawRoundRect(cx - w * 0.52f, cy - h * 0.52f, cx + w * 0.52f, cy + h * 0.52f, 14f, 14f, boxPaint);
    }

    private void drawShoulder(Canvas canvas, Drawable d, float left, float top, float w, float h, String label, boolean pressed) {
        if (d == null) return;
        canvas.save();
        if (pressed) {
            canvas.translate(0f, h * 0.08f);
            canvas.scale(0.97f, 0.97f, left + w * 0.5f, top + h * 0.5f);
        }
        d.setBounds((int) left, (int) top, (int) (left + w), (int) (top + h));
        d.draw(canvas);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(h * 0.44f);
        textPaint.setColor(pressed ? 0xFF38BDF8 : 0xFFFFFFFF);
        canvas.drawText(label, left + w * 0.5f, top + h * 0.65f, textPaint);
        canvas.restore();
    }

    private void drawDpadCluster(Canvas canvas, float cx, float cy, float size) {
        int half = (int) (size * 0.5f);
        if (svgDpadWell != null) {
            svgDpadWell.setBounds((int) cx - half, (int) cy - half, (int) cx + half, (int) cy + half);
            svgDpadWell.draw(canvas);
        }

        boolean up = (touchMask & SnesCore.BTN_UP) != 0;
        boolean down = (touchMask & SnesCore.BTN_DOWN) != 0;
        boolean left = (touchMask & SnesCore.BTN_LEFT) != 0;
        boolean right = (touchMask & SnesCore.BTN_RIGHT) != 0;

        float tilt = size * 0.012f;
        float tx = (right ? tilt : 0f) - (left ? tilt : 0f);
        float ty = (down ? tilt : 0f) - (up ? tilt : 0f);

        canvas.save();
        canvas.translate(tx, ty);
        if (svgDpadBody != null) {
            svgDpadBody.setBounds((int) cx - half, (int) cy - half, (int) cx + half, (int) cy + half);
            svgDpadBody.draw(canvas);
        }

        float armOffset = size * 0.27f;
        float arrowHalfW = size * 0.068f;
        float arrowH = size * 0.105f;
        drawDpadArrow(canvas, cx, cy - armOffset, arrowHalfW, -arrowH, true, up);
        drawDpadArrow(canvas, cx, cy + armOffset, arrowHalfW, arrowH, true, down);
        drawDpadArrow(canvas, cx - armOffset, cy, arrowHalfW, -arrowH, false, left);
        drawDpadArrow(canvas, cx + armOffset, cy, arrowHalfW, arrowH, false, right);
        canvas.restore();
    }

    private void drawDpadArrow(Canvas canvas, float tipX, float tipY, float halfW, float dirH, boolean vertical, boolean pressed) {
        arrowPath.reset();
        if (vertical) {
            arrowPath.moveTo(tipX, tipY + dirH * 0.5f);
            arrowPath.lineTo(tipX + halfW, tipY - dirH * 0.5f);
            arrowPath.lineTo(tipX - halfW, tipY - dirH * 0.5f);
        } else {
            arrowPath.moveTo(tipX + dirH * 0.5f, tipY);
            arrowPath.lineTo(tipX - dirH * 0.5f, tipY - halfW);
            arrowPath.lineTo(tipX - dirH * 0.5f, tipY + halfW);
        }
        arrowPath.close();
        arrowPaint.setStyle(Paint.Style.FILL);
        arrowPaint.setColor(pressed ? 0xFF38BDF8 : 0x2EFFFFFF);
        canvas.drawPath(arrowPath, arrowPaint);
    }

    private void drawPillButton(Canvas canvas, float cx, float cy, float w, float h, String label, boolean pressed) {
        if (svgPill == null) return;
        canvas.save();
        if (pressed) {
            canvas.scale(0.91f, 0.91f, cx, cy);
            canvas.translate(0f, h * 0.06f);
        }
        svgPill.setBounds((int) (cx - w * 0.5f), (int) (cy - h * 0.5f), (int) (cx + w * 0.5f), (int) (cy + h * 0.5f));
        svgPill.draw(canvas);
        canvas.restore();

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(h * 0.25f);
        textPaint.setColor(pressed ? 0xFF38BDF8 : 0xC8E2E8F0);
        canvas.drawText(label, cx, cy + h * 0.65f, textPaint);
    }

    private void drawAbxyCluster(Canvas canvas, float cx, float cy, float size) {
        int half = (int) (size * 0.5f);
        if (svgAbxyWell != null) {
            svgAbxyWell.setBounds((int) cx - half, (int) cy - half, (int) cx + half, (int) cy + half);
            svgAbxyWell.draw(canvas);
        }

        float offset = size * (61f / 230f);
        float btnSize = size * (64f / 230f);
        drawFaceButton(canvas, svgBtnX, cx, cy - offset, btnSize, "X", (touchMask & SnesCore.BTN_X) != 0);
        drawFaceButton(canvas, svgBtnY, cx - offset, cy, btnSize, "Y", (touchMask & SnesCore.BTN_Y) != 0);
        drawFaceButton(canvas, svgBtnA, cx + offset, cy, btnSize, "A", (touchMask & SnesCore.BTN_A) != 0);
        drawFaceButton(canvas, svgBtnB, cx, cy + offset, btnSize, "B", (touchMask & SnesCore.BTN_B) != 0);
    }

    private void drawFaceButton(Canvas canvas, Drawable d, float cx, float cy, float size, String label, boolean pressed) {
        if (d == null) return;
        canvas.save();
        if (pressed) {
            glowPaint.setStrokeWidth(size * 0.055f);
            canvas.drawCircle(cx, cy, size * 0.51f, glowPaint);
            canvas.scale(0.91f, 0.91f, cx, cy);
            canvas.translate(0f, size * 0.04f);
        }
        int half = (int) (size * 0.5f);
        d.setBounds((int) cx - half, (int) cy - half, (int) cx + half, (int) cy + half);
        d.draw(canvas);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(size * 0.36f);
        textPaint.setColor(0xFFFFFFFF);
        canvas.drawText(label, cx, cy + textPaint.getTextSize() * 0.35f, textPaint);
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0) return true;

        float basePad = Math.min(vw * 0.25f, vh * 0.44f);
        float dpadSize = basePad * grpScale[GRP_DPAD];
        float abxySize = basePad * 1.04f * grpScale[GRP_ABXY];
        float lW = basePad * 0.76f * grpScale[GRP_L];
        float lH = lW * (56f / 160f);
        float rW = basePad * 0.76f * grpScale[GRP_R];
        float rH = rW * (56f / 160f);
        float selW = basePad * 0.42f * grpScale[GRP_SELECT];
        float selH = selW * (50f / 80f);
        float staW = basePad * 0.42f * grpScale[GRP_START];
        float staH = staW * (50f / 80f);

        if (editMode) {
            return handleEditTouch(event, vw, vh,
                    new float[]{dpadSize, abxySize, lW, rW, selW, staW},
                    new float[]{dpadSize, abxySize, lH, rH, selH, staH});
        }

        if (!virtualPad) return true;

        int action = event.getActionMasked();
        int idx = event.getActionIndex();

        float dpadCx = grpCx[GRP_DPAD] * vw;
        float dpadCy = grpCy[GRP_DPAD] * vh;
        float abxyCx = grpCx[GRP_ABXY] * vw;
        float abxyCy = grpCy[GRP_ABXY] * vh;
        float abxyOffset = abxySize * (61f / 230f);
        float btnSize = abxySize * (64f / 230f);
        float lCx = grpCx[GRP_L] * vw;
        float lCy = grpCy[GRP_L] * vh;
        float rCx = grpCx[GRP_R] * vw;
        float rCy = grpCy[GRP_R] * vh;
        float selCx = grpCx[GRP_SELECT] * vw;
        float selCy = grpCy[GRP_SELECT] * vh;
        float staCx = grpCx[GRP_START] * vw;
        float staCy = grpCy[GRP_START] * vh;

        int newMask = 0;
        int count = event.getPointerCount();
        for (int i = 0; i < count; i++) {
            if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_CANCEL) && i == idx) {
                continue;
            }
            float px = event.getX(i);
            float py = event.getY(i);

            float dx = px - dpadCx;
            float dy = py - dpadCy;
            float dDist = (float) Math.hypot(dx, dy);
            float dRadius = dpadSize * 0.52f;
            if (dDist <= dRadius * 1.15f && dDist >= dRadius * 0.16f) {
                double angle = Math.atan2(dy, dx) * (180.0 / Math.PI);
                if (angle >= -157.5 && angle <= -22.5) newMask |= SnesCore.BTN_UP;
                if (angle >= 22.5 && angle <= 157.5) newMask |= SnesCore.BTN_DOWN;
                if (angle >= -67.5 && angle <= 67.5) newMask |= SnesCore.BTN_RIGHT;
                if (angle >= 112.5 || angle <= -112.5) newMask |= SnesCore.BTN_LEFT;
            }

            float captureR = btnSize * 0.72f;
            if (Math.hypot(px - abxyCx, py - (abxyCy - abxyOffset)) <= captureR) newMask |= SnesCore.BTN_X;
            if (Math.hypot(px - (abxyCx - abxyOffset), py - abxyCy) <= captureR) newMask |= SnesCore.BTN_Y;
            if (Math.hypot(px - (abxyCx + abxyOffset), py - abxyCy) <= captureR) newMask |= SnesCore.BTN_A;
            if (Math.hypot(px - abxyCx, py - (abxyCy + abxyOffset)) <= captureR) newMask |= SnesCore.BTN_B;

            if (Math.abs(px - lCx) <= lW * 0.6f && Math.abs(py - lCy) <= lH * 0.8f) newMask |= SnesCore.BTN_L;
            if (Math.abs(px - rCx) <= rW * 0.6f && Math.abs(py - rCy) <= rH * 0.8f) newMask |= SnesCore.BTN_R;

            if (Math.hypot(px - selCx, py - selCy) <= selW * 0.65f) newMask |= SnesCore.BTN_SELECT;
            if (Math.hypot(px - staCx, py - staCy) <= staW * 0.65f) newMask |= SnesCore.BTN_START;
        }

        if (newMask != touchMask) {
            touchMask = newMask;
            syncInput();
            invalidate();
        }
        return true;
    }

    private boolean handleEditTouch(MotionEvent event, int vw, int vh, float[] widths, float[] heights) {
        float px = event.getX();
        float py = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                activeDragGroup = -1;
                for (int i = 0; i < GRP_COUNT; i++) {
                    float cx = grpCx[i] * vw;
                    float cy = grpCy[i] * vh;
                    if (Math.abs(px - cx) <= widths[i] * 0.55f && Math.abs(py - cy) <= heights[i] * 0.55f) {
                        activeDragGroup = i;
                        selectedGroup = i;
                        dragOffsetX = cx - px;
                        dragOffsetY = cy - py;
                        notifyGroupSelected();
                        break;
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (activeDragGroup >= 0) {
                    float nx = Math.max(40f, Math.min(vw - 40f, px + dragOffsetX));
                    float ny = Math.max(40f, Math.min(vh - 40f, py + dragOffsetY));
                    if (snapToGrid) {
                        float step = getGridStepPx();
                        nx = Math.round(nx / step) * step;
                        ny = Math.round(ny / step) * step;
                    }
                    grpCx[activeDragGroup] = nx / vw;
                    grpCy[activeDragGroup] = ny / vh;
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                activeDragGroup = -1;
                invalidate();
                return true;
        }
        return true;
    }

    private int mapKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP: return SnesCore.BTN_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN: return SnesCore.BTN_DOWN;
            case KeyEvent.KEYCODE_DPAD_LEFT: return SnesCore.BTN_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return SnesCore.BTN_RIGHT;
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_Z: return SnesCore.BTN_B;
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_X: return SnesCore.BTN_A;
            case KeyEvent.KEYCODE_BUTTON_X:
            case KeyEvent.KEYCODE_A: return SnesCore.BTN_Y;
            case KeyEvent.KEYCODE_BUTTON_Y:
            case KeyEvent.KEYCODE_S: return SnesCore.BTN_X;
            case KeyEvent.KEYCODE_BUTTON_L1:
            case KeyEvent.KEYCODE_Q: return SnesCore.BTN_L;
            case KeyEvent.KEYCODE_BUTTON_R1:
            case KeyEvent.KEYCODE_W: return SnesCore.BTN_R;
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_ENTER: return SnesCore.BTN_START;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
            case KeyEvent.KEYCODE_SPACE: return SnesCore.BTN_SELECT;
            default: return 0;
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            if (!editMode) {
                menuCallback.onOpenXmbMenu();
            }
            return true;
        }
        int bit = mapKey(keyCode);
        if (bit != 0) {
            keyMask |= bit;
            syncInput();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        int bit = mapKey(keyCode);
        if (bit != 0) {
            keyMask &= ~bit;
            syncInput();
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if ((event.getSource() & android.view.InputDevice.SOURCE_JOYSTICK) == android.view.InputDevice.SOURCE_JOYSTICK
                && event.getAction() == MotionEvent.ACTION_MOVE) {
            float hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y);
            float stickX = event.getAxisValue(MotionEvent.AXIS_X);
            float stickY = event.getAxisValue(MotionEvent.AXIS_Y);

            float x = Math.abs(hatX) > 0.35f ? hatX : stickX;
            float y = Math.abs(hatY) > 0.35f ? hatY : stickY;

            int newAxisMask = 0;
            if (x < -0.35f) newAxisMask |= SnesCore.BTN_LEFT;
            if (x > 0.35f) newAxisMask |= SnesCore.BTN_RIGHT;
            if (y < -0.35f) newAxisMask |= SnesCore.BTN_UP;
            if (y > 0.35f) newAxisMask |= SnesCore.BTN_DOWN;

            if (newAxisMask != axisMask) {
                axisMask = newAxisMask;
                syncInput();
            }
            return true;
        }
        return super.onGenericMotionEvent(event);
    }
}
