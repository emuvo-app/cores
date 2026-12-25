package app.emuvo.common;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.style.ReplacementSpan;

/**
 * (owner 2026-12-19 02:01 «текст пен стрелка қисық тұрған сияқты») an icon inside a line of text, centred on the
 * middle of its capital letters (not on the font box, which sits lower and made the arrow look crooked).
 */
public final class IconSpan extends ReplacementSpan {
	private final Drawable d;
	private final Rect cap = new Rect();

	public IconSpan(Drawable d) {
		this.d = d;
	}

	@Override
	public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
		Rect b = d.getBounds();
		if (fm != null) {
			Paint.FontMetricsInt pf = p.getFontMetricsInt();
			fm.ascent = pf.ascent;
			fm.descent = pf.descent;
			fm.top = pf.top;
			fm.bottom = pf.bottom;
		}
		return b.right;
	}

	@Override
	public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
		p.getTextBounds("H", 0, 1, cap);
		float mid = y - cap.height() / 2f; // the middle of a capital letter on this baseline
		int h = d.getBounds().height();
		c.save();
		c.translate(x, mid - h / 2f);
		d.draw(c);
		c.restore();
	}
}
