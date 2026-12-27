package app.emuvo.common;

import android.content.Context;
import android.media.AudioManager;

/**
 * The audio focus of a game screen whose sound is Emuvo's own stream (N64, PS2): held while it is shown; another app's music
 * stops for it, a call silences it. Main thread. (No AndroidX here: the :n64 process.)
 */
public final class GameAudioFocus implements AudioManager.OnAudioFocusChangeListener {
	public interface Sound {
		void on(boolean on);
	}

	private final AudioManager am;
	private final Sound sound;
	private boolean held;

	public GameAudioFocus(Context c, Sound s) {
		am = (AudioManager) c.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
		sound = s;
	}

	@SuppressWarnings("deprecation")
	public void take() {
		if (held || am == null) return;
		held = am.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
				== AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
		sound.on(held);
	}

	@SuppressWarnings("deprecation")
	public void leave() {
		if (held) am.abandonAudioFocus(this);
		held = false;
	}

	@Override
	public void onAudioFocusChange(int change) {
		if (change == AudioManager.AUDIOFOCUS_GAIN) sound.on(true);
		else if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) sound.on(false);
	}
}
