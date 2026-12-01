package com.gfxhook.patcher;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private static final int REQ_PICK = 1, REQ_SAVE = 2;
    private TextView status;
    private Button pick;
    private byte[] patched;
    private String fileName = "libnba2k20_clean_opt.so";

    @Override
    protected void onCreate(Bundle s) {
        super.onCreate(s);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = new TextView(this);
        title.setText("Lib Patcher");
        title.setTextSize(26);
        root.addView(title);

        TextView info = new TextView(this);
        info.setText("Pick the game's .so (for example libnba2k20_clean_opt.so). "
                + "The app makes it load libgfxhook.so and asks where to save the patched copy. "
                + "Keep the same file name when saving.");
        info.setPadding(0, pad / 2, 0, pad);
        root.addView(info);

        pick = new Button(this);
        pick.setText("Pick .so and patch");
        pick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                startActivityForResult(i, REQ_PICK);
            }
        });
        root.addView(pick);

        status = new TextView(this);
        status.setPadding(0, pad, 0, 0);
        root.addView(status);
        setContentView(root);
    }

    private void say(final String t) {
        runOnUiThread(new Runnable() { @Override public void run() { status.setText(t); } });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (req == REQ_PICK) {
            say("Patching...");
            pick.setEnabled(false);
            new Thread(new Runnable() {
                @Override public void run() { doPatch(uri); }
            }).start();
        } else if (req == REQ_SAVE) {
            try {
                OutputStream o = getContentResolver().openOutputStream(uri, "wt");
                o.write(patched);
                o.close();
                say("Saved. Put it in lib/arm64-v8a/ of your APK.");
            } catch (Exception e) {
                say("Save failed: " + e);
            }
        }
    }

    private void doPatch(Uri uri) {
        try {
            String name = null;
            long size = -1;
            Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                        int si = c.getColumnIndex(OpenableColumns.SIZE);
                        if (ni >= 0) name = c.getString(ni);
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
                    }
                } finally { c.close(); }
            }
            if (name != null) fileName = name;

            InputStream in = getContentResolver().openInputStream(uri);
            byte[] d;
            if (size > 0 && size < 400L * 1024 * 1024) {
                d = new byte[(int) size];
                int off = 0, r;
                while (off < d.length && (r = in.read(d, off, d.length - off)) > 0) off += r;
                if (off != d.length) throw new Exception("Could not read the whole file.");
            } else {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[1 << 16];
                int r;
                while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
                d = bo.toByteArray();
            }
            in.close();

            String reused = Patcher.patch(d);
            patched = d;
            say("Patched OK (" + reused.length() + "-char symbol name reused). Now choose where to save.");
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/octet-stream");
            i.putExtra(Intent.EXTRA_TITLE, fileName);
            startActivityForResult(i, REQ_SAVE);
        } catch (Patcher.Fail f) {
            say(f.getMessage());
        } catch (Throwable t) {
            say("Error: " + t);
        } finally {
            runOnUiThread(new Runnable() { @Override public void run() { pick.setEnabled(true); } });
        }
    }
              }
