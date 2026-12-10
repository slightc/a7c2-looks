package app.a7c2.looks;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

final class PhotoCompare extends View {
    private final Bitmap original, filtered;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF image = new RectF();
    private float before = .5f;

    PhotoCompare(Context context, Bitmap original, Bitmap filtered) {
        super(context);
        this.original = original;
        this.filtered = filtered;
        setContentDescription("对比照片，左侧原图，右侧滤镜预览");
    }

    void split(float position) {
        before = position;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        float scale = Math.min(getWidth() / (float) original.getWidth(), getHeight() / (float) original.getHeight());
        float width = original.getWidth() * scale, height = original.getHeight() * scale;
        float x = (getWidth() - width) / 2, y = (getHeight() - height) / 2;
        image.set(x, y, x + width, y + height);
        paint.setColor(0xfff2f4f7);
        canvas.drawColor(0xfff2f4f7);
        canvas.drawBitmap(filtered, null, image, paint);
        float divider = x + before * width;
        canvas.save();
        canvas.clipRect(x, y, divider, y + height);
        canvas.drawBitmap(original, null, image, paint);
        canvas.restore();
        if (before > 0 && before < 1) {
            paint.setColor(0xffffffff);
            paint.setStrokeWidth(getResources().getDisplayMetrics().density * 2);
            canvas.drawLine(divider, y, divider, y + height, paint);
        }
    }
}
