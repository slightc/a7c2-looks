package app.a7c2.looks;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

final class SectionIcon extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int section;

    SectionIcon(Context context, int section, int color) {
        super(context);
        this.section = section;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.55f);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.save();
        canvas.scale(getWidth()/24f, getHeight()/24f);
        Path line = new Path();
        switch (section) {
            case 0:
                for (int y = 3; y <= 13; y += 10) for (int x = 3; x <= 13; x += 10)
                    canvas.drawRoundRect(x, y, x+8, y+8, 1.7f, 1.7f, paint);
                break;
            case 1:
                line.moveTo(7,18);
                line.cubicTo(1,18,1,10,7,10);
                line.cubicTo(8,3,17,3,18,10);
                line.cubicTo(24,10,24,18,18,18);
                line.close();
                canvas.drawPath(line,paint);
                break;
            case 2:
                line.moveTo(3,7); line.lineTo(7,7); line.lineTo(9,4); line.lineTo(15,4);
                line.lineTo(17,7); line.lineTo(21,7); line.lineTo(21,20); line.lineTo(3,20); line.close();
                canvas.drawPath(line,paint); canvas.drawCircle(12,13.5f,3.5f,paint);
                break;
            default:
                for (int y = 6; y <= 18; y += 6) {
                    int x = y == 12 ? 15 : 8;
                    canvas.drawLine(3,y,x-2,y,paint);
                    canvas.drawLine(x+2,y,21,y,paint);
                    canvas.drawCircle(x,y,2,paint);
                }
        }
        canvas.restore();
    }
}
