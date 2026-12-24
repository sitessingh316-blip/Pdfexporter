package com.sahil.pdfexporter;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.DeflaterOutputStream;

public class MainActivity extends Activity {
    private final ArrayList<Uri> photos = new ArrayList<>();
    private Button pick, share;
    private CheckBox a4;
    private TextView status;
    private boolean busy;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        pick = new Button(this);
        pick.setText("Photos select karo");
        a4 = new CheckBox(this);
        a4.setText("A4 page (off = photo jitna page)");
        share = new Button(this);
        share.setText("PDF share karo");
        status = new TextView(this);
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, pad, 0, 0);
        box.addView(pick);
        box.addView(a4);
        box.addView(share);
        box.addView(status);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(box);
        setContentView(scroll);

        pick.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, 1);
        });
        share.setOnClickListener(v -> makeAndShare());

        if (saved != null) {
            ArrayList<Uri> old = saved.getParcelableArrayList("photos");
            if (old != null) photos.addAll(old);
        } else {
            receive(getIntent());
        }
        refresh();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putParcelableArrayList("photos", photos);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (!busy) { receive(intent); refresh(); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request != 1 || result != RESULT_OK || data == null) return;
        photos.clear();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) photos.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) {
            photos.add(data.getData());
        }
        refresh();
    }

    /** Photos sent here from the gallery's own share menu. */
    @SuppressWarnings("deprecation")
    private void receive(Intent intent) {
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) { photos.clear(); photos.add(u); }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) { photos.clear(); photos.addAll(list); }
        }
    }

    private void refresh() {
        pick.setEnabled(!busy);
        share.setEnabled(!busy && !photos.isEmpty());
        status.setText(photos.isEmpty() ? "Koi photo select nahi hai" : photos.size() + " photo select hui");
    }

    private void makeAndShare() {
        busy = true;
        refresh();
        final List<Uri> list = new ArrayList<>(photos);
        final boolean useA4 = a4.isChecked();
        new Thread(() -> {
            ArrayList<Uri> pdfs = new ArrayList<>();
            int failed = 0;
            File root = new File(getCacheDir(), "share");
            clean(root);
            String batch = String.valueOf(System.currentTimeMillis());
            File dir = new File(root, batch);
            dir.mkdirs();
            Set<String> used = new HashSet<>();
            for (int i = 0; i < list.size(); i++) {
                final int n = i + 1;
                runOnUiThread(() -> status.setText("PDF ban raha hai " + n + "/" + list.size()));
                try {
                    String name = uniqueName(list.get(i), used);
                    PdfWriter.Image img = load(list.get(i));
                    try (OutputStream out = new BufferedOutputStream(new FileOutputStream(new File(dir, name)))) {
                        PdfWriter.write(img, useA4, out);
                    }
                    pdfs.add(new Uri.Builder().scheme("content").authority(getPackageName() + ".files")
                            .appendPath(batch).appendPath(name).build());
                } catch (Exception | OutOfMemoryError e) {
                    failed++;
                }
            }
            final int bad = failed;
            runOnUiThread(() -> {
                busy = false;
                refresh();
                if (pdfs.isEmpty()) { status.setText("PDF nahi ban payi"); return; }
                status.setText(pdfs.size() + " PDF tayyar" + (bad > 0 ? ", " + bad + " photo nahi bani" : ""));
                send(pdfs);
            });
        }).start();
    }

    private void send(ArrayList<Uri> pdfs) {
        Intent i = new Intent(pdfs.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE);
        i.setType("application/pdf");
        if (pdfs.size() == 1) i.putExtra(Intent.EXTRA_STREAM, pdfs.get(0));
        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, pdfs);
        ClipData clip = ClipData.newRawUri("PDF", pdfs.get(0));
        for (int k = 1; k < pdfs.size(); k++) clip.addItem(new ClipData.Item(pdfs.get(k)));
        i.setClipData(clip);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(i, "PDF share karo"));
        } catch (RuntimeException e) {
            status.setText("Share nahi hua, kam photos select karke dekho");
        }
    }

    /** Removes temporary PDFs older than one day; newer ones may still be uploading. */
    private static void clean(File root) {
        File[] dirs = root.listFiles();
        if (dirs == null) return;
        for (File d : dirs) {
            if (System.currentTimeMillis() - d.lastModified() < 86_400_000L) continue;
            File[] files = d.listFiles();
            if (files != null) for (File f : files) f.delete();
            d.delete();
        }
    }

    private String uniqueName(Uri uri, Set<String> used) {
        String base = "photo";
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) base = c.getString(0);
        } catch (RuntimeException ignored) { }
        base = base.replaceAll("\\.[^.]*$", "").replaceAll("[^\\p{L}\\p{M}\\p{N} ._-]", "_").replaceAll("^\\.+", "");
        if (base.length() > 60) base = base.substring(0, 60);
        if (base.isEmpty()) base = "photo";
        String name = base + ".pdf";
        for (int k = 2; !used.add(name.toLowerCase()); k++) name = base + "-" + k + ".pdf";
        return name;
    }

    private PdfWriter.Image load(Uri uri) throws IOException {
        byte[] bytes;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) all.write(buf, 0, n);
            bytes = all.toByteArray();
        }
        int orient = 1;
        try {
            orient = new ExifInterface(new ByteArrayInputStream(bytes))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        } catch (IOException ignored) { }

        PdfWriter.Image jpeg = PdfWriter.jpeg(bytes);
        if (jpeg != null) { jpeg.orient = orient; return jpeg; }

        // PNG, WebP, HEIC: decode and store the pixels without loss
        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        if (bmp == null) throw new IOException("Photo nahi khuli");
        PdfWriter.Image img = new PdfWriter.Image();
        img.w = bmp.getWidth();
        img.h = bmp.getHeight();
        img.orient = bytes.length > 1 && (bytes[0] & 255) == 255 ? orient : 1;
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (DeflaterOutputStream z = new DeflaterOutputStream(packed)) {
            Bitmap row = Bitmap.createBitmap(img.w, 1, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(row);
            int[] px = new int[img.w];
            byte[] rgb = new byte[img.w * 3];
            for (int y = 0; y < img.h; y++) {
                canvas.drawColor(Color.WHITE);
                canvas.drawBitmap(bmp, 0, -y, null);
                row.getPixels(px, 0, img.w, 0, 0, img.w, 1);
                for (int x = 0, k = 0; x < img.w; x++) {
                    rgb[k++] = (byte) (px[x] >> 16);
                    rgb[k++] = (byte) (px[x] >> 8);
                    rgb[k++] = (byte) px[x];
                }
                z.write(rgb);
            }
            row.recycle();
        }
        bmp.recycle();
        img.data = packed.toByteArray();
        return img;
    }
}
