/*
 * Copyright (C) 2026 Emuvo
 * SPDX-License-Identifier: MIT
 */
package app.emuvo.openhost;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import app.emuvo.common.GamePaths;
import app.emuvo.common.Platform;

/**
 * The open host's only screen: choose a game file, choose the platform, «Launch». The file is
 * copied into the app (files/retro/games/&lt;id&gt;, the layout of app.emuvo.common.GamePaths),
 * then the engine opens it (EngineLaunch).
 * Tests: adb shell am start -n app.emuvo.open.debug/app.emuvo.openhost.LauncherActivity
 *   --es path &lt;file the app can read&gt; --es platform gba [--es engine armsx2] --ez autostart true
 */
public class LauncherActivity extends Activity {
	private static final String TAG = "OpenHost";
	private static final int PICK = 1;
	static final String PREFS = "open_host_games";

	private final List<Platform> platforms = new ArrayList<>();
	private Spinner platformList;
	private TextView fileLabel;
	private Uri picked;
	private String pickedName;

	@Override
	protected void onCreate(Bundle savedInstanceState) {
		super.onCreate(savedInstanceState);
		for (Platform p : Platform.values()) if (p != Platform.JAVA) platforms.add(p);
		LinearLayout box = new LinearLayout(this);
		box.setOrientation(LinearLayout.VERTICAL);
		int pad = (int) (24 * getResources().getDisplayMetrics().density);
		box.setPadding(pad, pad, pad, pad);
		TextView title = new TextView(this);
		title.setText("Emuvo open host");
		title.setTextSize(22);
		box.addView(title);
		TextView note = new TextView(this);
		note.setText("Open-source build of Emuvo's game engines (GPL / MIT modules). Choose a game file you own and its system.");
		box.addView(note);
		Button choose = new Button(this);
		choose.setText("Choose game file");
		choose.setOnClickListener(v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
				.addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK));
		box.addView(choose);
		fileLabel = new TextView(this);
		fileLabel.setText("No file chosen");
		box.addView(fileLabel);
		platformList = new Spinner(this);
		List<String> names = new ArrayList<>();
		for (Platform p : platforms) names.add(p.title);
		names.add(Platform.PS2.title + " (ARMSX2)");
		platformList.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
		box.addView(platformList);
		Button launch = new Button(this);
		launch.setText("Launch");
		launch.setOnClickListener(v -> launchPicked());
		box.addView(launch);
		setContentView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

		autostart(getIntent());
	}

	@Override
	protected void onNewIntent(Intent intent) {
		super.onNewIntent(intent);
		autostart(intent);
	}

	/** adb: start a game file the app can read, without the file picker (tools/ci/open-build.sh) */
	private void autostart(Intent in) {
		if (in.getBooleanExtra("autostart", false) && in.getStringExtra("path") != null) {
			Platform p = Platform.byId(in.getStringExtra("platform"));
			if (p == null) {
				Log.w(TAG, "unknown platform " + in.getStringExtra("platform"));
				return;
			}
			File src = new File(in.getStringExtra("path"));
			String engine = in.getStringExtra("engine");
			new Thread(() -> {
				// a file already in the app's own data (the test copies it there) is used where it is
				if (src.getAbsolutePath().startsWith(getFilesDir().getAbsolutePath()) && src.isFile()) {
					GameRecord g = remember(this, newRecord(src.getName()), src, p, engine);
					runOnUiThread(() -> EngineLaunch.start(this, p, engine, g.id, g.title, g.file));
					return;
				}
				try (InputStream is = new FileInputStream(src)) {
					GameRecord g = store(this, is, src.getName(), p, engine);
					runOnUiThread(() -> EngineLaunch.start(this, p, engine, g.id, g.title, g.file));
				} catch (IOException | RuntimeException e) {
					Log.w(TAG, "copy " + src, e);
					Log.d("MBTEST", "open host autostart failed: " + e);
				}
			}, "open-host-copy").start();
		}
	}

	@Override
	protected void onActivityResult(int requestCode, int resultCode, Intent data) {
		super.onActivityResult(requestCode, resultCode, data);
		if (requestCode != PICK || resultCode != RESULT_OK || data == null || data.getData() == null) return;
		picked = data.getData();
		pickedName = displayName(picked);
		fileLabel.setText(pickedName);
	}

	private void launchPicked() {
		if (picked == null) {
			Toast.makeText(this, "Choose a game file first", Toast.LENGTH_SHORT).show();
			return;
		}
		int pos = platformList.getSelectedItemPosition();
		Platform p = pos < platforms.size() ? platforms.get(pos) : Platform.PS2;
		String engine = pos < platforms.size() ? null : EngineLaunch.ENGINE_ARMSX2;
		Uri uri = picked;
		String name = pickedName != null ? pickedName : "game";
		new Thread(() -> {
			try (InputStream is = getContentResolver().openInputStream(uri)) {
				GameRecord g = store(this, is, name, p, engine);
				runOnUiThread(() -> EngineLaunch.start(this, p, engine, g.id, g.title, g.file));
			} catch (IOException | RuntimeException e) {
				Log.w(TAG, "copy", e);
				runOnUiThread(() -> Toast.makeText(this, "Cannot read the file", Toast.LENGTH_LONG).show());
			}
		}, "open-host-copy").start();
	}

	private String displayName(Uri uri) {
		try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
			if (c != null && c.moveToFirst()) return c.getString(0);
		} catch (RuntimeException e) {
			Log.w(TAG, "name", e);
		}
		return "game";
	}

	static final class GameRecord {
		String id, title;
		File file;
	}

	/** Copies the game into the app and remembers it (for «start again» from a game screen). */
	static GameRecord store(Context c, InputStream in, String name, Platform p, String engine) throws IOException {
		GameRecord g = newRecord(name);
		File dir = GamePaths.gameDir(c, g.id);
		//noinspection ResultOfMethodCallIgnored
		dir.mkdirs();
		g.file = new File(dir, name.replaceAll("[/\\\\]", "_"));
		try (OutputStream out = new FileOutputStream(g.file)) {
			byte[] buf = new byte[1 << 16];
			int n;
			while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
		}
		return remember(c, g, g.file, p, engine);
	}

	static GameRecord newRecord(String name) {
		GameRecord g = new GameRecord();
		g.id = UUID.randomUUID().toString();
		g.title = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
		return g;
	}

	static GameRecord remember(Context c, GameRecord g, File file, Platform p, String engine) {
		g.file = file;
		SharedPreferences prefs = c.getSharedPreferences(PREFS, MODE_PRIVATE);
		prefs.edit().putString(g.id, p.id + "\n" + (engine != null ? engine : "") + "\n" + g.title + "\n" + g.file.getAbsolutePath()).commit();
		Log.d("MBTEST", "open host stored " + p.id + " " + g.id + " " + g.file.length() + " bytes");
		return g;
	}
}
