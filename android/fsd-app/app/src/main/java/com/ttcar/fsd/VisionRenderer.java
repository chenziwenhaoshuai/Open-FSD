package com.ttcar.fsd;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

public final class VisionRenderer {
    private static final int WIDTH = 480;
    private static final int HEIGHT = 640;
    private static final float MAP_FORWARD_MIN = 0.05f;
    private static final float MAP_FORWARD_MAX = 8.00f;
    private static final float MAP_HALF_WIDTH = 4.00f;
    private static final float MAP_RES = 0.04f;
    private static final int MAP_NX =
            Math.round((MAP_FORWARD_MAX - MAP_FORWARD_MIN) / MAP_RES);
    private static final int MAP_NY = Math.round(2f * MAP_HALF_WIDTH / MAP_RES);

    private final FrameHub frameHub;
    private final AppSettings settings;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] palette = new int[256];

    public VisionRenderer(FrameHub frameHub, AppSettings settings) {
        this.frameHub = frameHub;
        this.settings = settings;
        buildPalette();
        text.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }

    public void renderDepth(DepthEngine.DepthFrame depth) {
        Bitmap bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[WIDTH * HEIGHT];
        for (int y = 0; y < HEIGHT; y++) {
            int sy = Math.min(
                    depth.height - 1,
                    Math.max(0, y * depth.height / HEIGHT));
            for (int x = 0; x < WIDTH; x++) {
                int sx = Math.min(
                        depth.width - 1,
                        Math.max(0, x * depth.width / WIDTH));
                float value = depth.display[sy * depth.width + sx];
                int index = Math.max(0, Math.min(255, Math.round(value * 255f)));
                pixels[y * WIDTH + x] = palette[index];
            }
        }
        bitmap.setPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT);
        Canvas canvas = new Canvas(bitmap);
        drawBadge(
                canvas,
                14,
                14,
                "Depth Anything V2 / 相对深度",
                Color.rgb(195, 225, 245));
        text.setTextSize(13);
        text.setColor(Color.rgb(255, 80, 70));
        canvas.drawText("近 / 亮", 14, HEIGHT - 18, text);
        text.setColor(Color.rgb(155, 92, 210));
        text.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("远 / 暗", WIDTH - 14, HEIGHT - 18, text);
        text.setColor(Color.rgb(215, 232, 244));
        text.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(
                "相对逆深度 / 近亮远暗",
                WIDTH * 0.5f,
                HEIGHT - 18,
                text);
        text.setTextAlign(Paint.Align.LEFT);
        byte[] jpeg = compress(bitmap);
        bitmap.recycle();
        if (jpeg != null) {
            frameHub.submitDepth(jpeg);
        }
    }

    public void renderSr(
            AutoPilot.Ground ground,
            AutoPilot.LocalMap map,
            AutoPilot.Plan plan) {
        Bitmap bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        paint.setShader(new LinearGradient(
                0,
                0,
                0,
                HEIGHT,
                new int[]{Color.rgb(3, 7, 12), Color.rgb(5, 18, 23)},
                null,
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, WIDTH, HEIGHT, paint);
        paint.setShader(null);

        float focal = WIDTH / (2f * (float) Math.tan(
                Math.toRadians(settings.horizontalFovDeg()) * 0.5f));
        Projector projector = new Projector(ground, focal);

        drawFloor(canvas, projector);
        drawObstacles(canvas, projector, map);
        drawPath(canvas, projector, plan);

        drawBadge(canvas, 14, 14, "三维占用 / 规划视角", Color.rgb(195, 225, 245));
        drawBadge(
                canvas,
                WIDTH - 14 - measureBadge(plan.state),
                14,
                plan.state,
                plan.stop ? Color.rgb(255, 82, 94) : Color.rgb(80, 240, 155));
        text.setTextSize(13);
        text.setColor(Color.rgb(180, 202, 218));
        String footer = String.format(
                Locale.US,
                "路径 %.2f米   居中 %.2f米   走廊 %.0f%%",
                plan.pathFreeM,
                plan.centerErrorM,
                plan.centerlineConfidence * 100f);
        if (plan.launchAssistPct > 0) {
            footer += String.format(
                    Locale.US,
                    "   起步助力 +%d%%",
                    plan.launchAssistPct);
        }
        canvas.drawText(
                footer,
                14,
                HEIGHT - 18,
                text);

        byte[] jpeg = compress(bitmap);
        bitmap.recycle();
        if (jpeg != null) {
            frameHub.submitSr(jpeg);
        }
    }

    private void drawFloor(Canvas canvas, Projector projector) {
        for (float x = 0.10f; x < MAP_FORWARD_MAX; x += 0.35f) {
            for (float y = -MAP_HALF_WIDTH; y < MAP_HALF_WIDTH; y += 0.50f) {
                int shade = ((Math.round(x * 10)
                        + Math.round((y + MAP_HALF_WIDTH + 0.4f) * 10)) & 1) == 0
                        ? Color.rgb(9, 31, 33)
                        : Color.rgb(8, 27, 29);
                fillQuad(
                        canvas,
                        projector,
                        x,
                        y,
                        x + 0.35f,
                        y + 0.50f,
                        0f,
                        shade);
            }
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f);
        paint.setColor(Color.argb(100, 65, 130, 130));
        for (float x = 0.5f; x <= MAP_FORWARD_MAX; x += 0.5f) {
            drawWorldLine(
                    canvas,
                    projector,
                    x,
                    -MAP_HALF_WIDTH,
                    x,
                    MAP_HALF_WIDTH,
                    0f);
        }
        for (float y = -MAP_HALF_WIDTH; y <= MAP_HALF_WIDTH; y += 0.5f) {
            drawWorldLine(
                    canvas,
                    projector,
                    0.1f,
                    y,
                    MAP_FORWARD_MAX,
                    y,
                    0f);
        }
    }

    private void drawObstacles(
            Canvas canvas,
            Projector projector,
            AutoPilot.LocalMap map) {
        paint.setStyle(Paint.Style.FILL);
        for (int ix = MAP_NX - 1; ix >= 0; ix--) {
            for (int iy = 0; iy < MAP_NY; iy++) {
                int index = ix * MAP_NY + iy;
                if (!map.occupied[index]) {
                    continue;
                }
                float height = Math.max(0.02f, map.height[index]);
                float forward = MAP_FORWARD_MIN + (ix + 0.5f) * MAP_RES;
                float lateral = -MAP_HALF_WIDTH + (iy + 0.5f) * MAP_RES;
                float half = MAP_RES * 0.46f;
                float[] bl = projector.project(forward, lateral - half, 0f);
                float[] br = projector.project(forward, lateral + half, 0f);
                float[] tl = projector.project(forward, lateral - half, height);
                float[] tr = projector.project(forward, lateral + half, height);
                if (bl == null || br == null || tl == null || tr == null) {
                    continue;
                }
                Path path = new Path();
                path.moveTo(bl[0], bl[1]);
                path.lineTo(br[0], br[1]);
                path.lineTo(tr[0], tr[1]);
                path.lineTo(tl[0], tl[1]);
                path.close();
                int alpha = height > 0.65f ? 235 : height > 0.25f ? 210 : 180;
                paint.setColor(Color.argb(alpha, 245, 138, 38));
                canvas.drawPath(path, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1f);
                paint.setColor(Color.argb(190, 255, 188, 80));
                canvas.drawPath(path, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }
    }

    private void drawPath(
            Canvas canvas,
            Projector projector,
            AutoPilot.Plan plan) {
        if (plan.pathX == null || plan.pathX.length < 2) {
            return;
        }
        Path path = new Path();
        boolean started = false;
        for (int i = 0; i < plan.pathX.length; i++) {
            float[] point = projector.project(
                    plan.pathX[i],
                    plan.pathY[i],
                    0.025f);
            if (point == null) {
                continue;
            }
            if (!started) {
                path.moveTo(point[0], point[1]);
                started = true;
            } else {
                path.lineTo(point[0], point[1]);
            }
        }
        if (!started) {
            return;
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(Color.argb(70, 55, 220, 255));
        paint.setStrokeWidth(16f);
        canvas.drawPath(path, paint);
        paint.setColor(plan.stop ? Color.rgb(255, 72, 86) : Color.rgb(52, 220, 255));
        paint.setStrokeWidth(5f);
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawWorldLine(
            Canvas canvas,
            Projector projector,
            float x0,
            float y0,
            float x1,
            float y1,
            float height) {
        float[] a = projector.project(x0, y0, height);
        float[] b = projector.project(x1, y1, height);
        if (a != null && b != null) {
            canvas.drawLine(a[0], a[1], b[0], b[1], paint);
        }
    }

    private void fillQuad(
            Canvas canvas,
            Projector projector,
            float x0,
            float y0,
            float x1,
            float y1,
            float height,
            int color) {
        float[] a = projector.project(x0, y0, height);
        float[] b = projector.project(x1, y0, height);
        float[] c = projector.project(x1, y1, height);
        float[] d = projector.project(x0, y1, height);
        if (a == null || b == null || c == null || d == null) {
            return;
        }
        Path path = new Path();
        path.moveTo(a[0], a[1]);
        path.lineTo(b[0], b[1]);
        path.lineTo(c[0], c[1]);
        path.lineTo(d[0], d[1]);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }

    private void drawBadge(Canvas canvas, float x, float y, String label, int color) {
        text.setTextSize(12);
        float width = text.measureText(label) + 20f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(190, 4, 10, 15));
        canvas.drawRoundRect(x, y, x + width, y + 30f, 8f, 8f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(Color.argb(120, 100, 150, 180));
        canvas.drawRoundRect(x, y, x + width, y + 30f, 8f, 8f, paint);
        text.setColor(color);
        canvas.drawText(label, x + 10f, y + 20f, text);
    }

    private float measureBadge(String label) {
        text.setTextSize(12);
        return text.measureText(label) + 20f;
    }

    private byte[] compress(Bitmap bitmap) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(48 * 1024);
            bitmap.compress(Bitmap.CompressFormat.JPEG, 70, out);
            return out.toByteArray();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void buildPalette() {
        float[] positions = {
                0.00f, 0.14f, 0.29f, 0.43f, 0.57f, 0.71f, 0.86f, 1.00f
        };
        int[][] stops = {
                {0, 0, 4},
                {31, 12, 72},
                {85, 15, 109},
                {136, 34, 106},
                {186, 54, 85},
                {227, 89, 51},
                {249, 140, 10},
                {252, 255, 164}
        };
        for (int i = 0; i < 256; i++) {
            float value = i / 255f;
            int index = 0;
            while (index < positions.length - 2
                    && value > positions[index + 1]) {
                index++;
            }
            float span = positions[index + 1] - positions[index];
            float frac = Math.max(0f, Math.min(1f,
                    (value - positions[index]) / Math.max(1e-6f, span)));
            int r = Math.round(stops[index][0] * (1f - frac) + stops[index + 1][0] * frac);
            int g = Math.round(stops[index][1] * (1f - frac) + stops[index + 1][1] * frac);
            int b = Math.round(stops[index][2] * (1f - frac) + stops[index + 1][2] * frac);
            palette[i] = Color.rgb(r, g, b);
        }
    }

    private static final class Projector {
        final AutoPilot.Ground ground;
        final float focal;

        Projector(AutoPilot.Ground ground, float focal) {
            this.ground = ground;
            this.focal = focal;
        }

        float[] project(float forward, float lateral, float height) {
            float x = ground.origin[0]
                    + ground.forward[0] * forward
                    + ground.left[0] * lateral
                    + ground.normal[0] * height;
            float y = ground.origin[1]
                    + ground.forward[1] * forward
                    + ground.left[1] * lateral
                    + ground.normal[1] * height;
            float z = ground.origin[2]
                    + ground.forward[2] * forward
                    + ground.left[2] * lateral
                    + ground.normal[2] * height;
            if (z <= 0.08f) {
                return null;
            }
            return new float[]{
                    WIDTH * 0.5f + focal * x / z,
                    HEIGHT * 0.5f + focal * y / z
            };
        }
    }
}
