package fr.nova.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

import java.util.List;

/** Affiche un numéro sur chaque élément touchable de l'écran. */
final class NumbersView extends View {
    private final List<Rect> targets;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final int[] origin = new int[2];
    private final float density;

    NumbersView(Context context, List<Rect> targets) {
        super(context);
        this.targets = targets;
        density = context.getResources().getDisplayMetrics().density;
        paint.setTextSize(15 * density);
        paint.setFakeBoldText(true);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    @Override protected void onDraw(Canvas canvas) {
        getLocationOnScreen(origin);
        float h = 22 * density;
        for (int i = 0; i < targets.size(); i++) {
            String label = String.valueOf(i + 1);
            Rect r = targets.get(i);
            float w = paint.measureText(label) + 12 * density;
            float x = Math.max(0, Math.min(getWidth() - w, r.left - origin[0]));
            float y = Math.max(0, Math.min(getHeight() - h, r.top - origin[1]));
            box.set(x, y, x + w, y + h);
            paint.setColor(Color.parseColor("#FFC861"));
            canvas.drawRoundRect(box, 5 * density, 5 * density, paint);
            paint.setColor(Color.BLACK);
            canvas.drawText(label, box.centerX(), y + h * .74f, paint);
        }
    }
}
