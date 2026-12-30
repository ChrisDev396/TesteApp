package com.games.testeapp;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Vídeo em Movies/TesteApp, visível na galeria só depois de concluído. */
final class ArquivoVideo {
    private final Context contexto;
    private Uri uri;
    private File arquivo;
    private final ParcelFileDescriptor descritor;

    ArquivoVideo(Context contexto) throws IOException {
        this.contexto = contexto;
        String nome = "VID_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(new Date()) + ".mp4";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.DISPLAY_NAME, nome);
            v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            v.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/TesteApp");
            v.put(MediaStore.Video.Media.IS_PENDING, 1);
            ContentResolver r = contexto.getContentResolver();
            uri = r.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("MediaStore recusou o arquivo");
            descritor = r.openFileDescriptor(uri, "rw");
            if (descritor == null) throw new IOException("Arquivo sem descritor");
        } else {
            File pasta = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_MOVIES), "TesteApp");
            if (!pasta.isDirectory() && !pasta.mkdirs()) throw new IOException("Pasta não criada");
            arquivo = new File(pasta, nome);
            descritor = ParcelFileDescriptor.open(arquivo,
                    ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_READ_WRITE);
        }
    }

    FileDescriptor descritor() {
        return descritor.getFileDescriptor();
    }

    void concluir() {
        fechar();
        if (uri != null) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.IS_PENDING, 0);
            contexto.getContentResolver().update(uri, v, null, null);
        } else {
            MediaScannerConnection.scanFile(contexto, new String[]{arquivo.getPath()}, null, null);
        }
    }

    void descartar() {
        fechar();
        if (uri != null) contexto.getContentResolver().delete(uri, null, null);
        else arquivo.delete();
    }

    private void fechar() {
        try {
            descritor.close();
        } catch (IOException ignorado) {
            // O MediaRecorder já terminou de escrever.
        }
    }
}
