package com.codex.xraylite;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;

import org.json.JSONArray;

import android.content.Context;

final class ProfileStore {
    private ProfileStore() {}

    static File file(Context context) {
        return new File(context.getFilesDir(), "profiles.json");
    }

    static JSONArray load(Context context) {
        File source = file(context);
        File backup = new File(source.getAbsolutePath() + ".bak");
        if (!source.exists() && !backup.exists()) return new JSONArray();
        try {
            return read(source);
        } catch (Exception broken) {
            try { return read(backup); } catch (Exception ignored) { return new JSONArray(); }
        }
    }

    static void save(Context context, JSONArray profiles) throws Exception {
        File target = file(context);
        File temporary = new File(target.getAbsolutePath() + ".tmp");
        File backup = new File(target.getAbsolutePath() + ".bak");
        FileOutputStream output = new FileOutputStream(temporary, false);
        output.write(profiles.toString().getBytes("UTF-8"));
        output.flush();
        output.getFD().sync();
        output.close();
        if (backup.exists() && !backup.delete()) throw new Exception("profiles backup delete");
        if (target.exists() && !target.renameTo(backup)) throw new Exception("profiles backup");
        if (!temporary.renameTo(target)) {
            if (backup.exists()) backup.renameTo(target);
            throw new Exception("profiles rename");
        }
        if (backup.exists()) backup.delete();
    }

    private static JSONArray read(File source) throws Exception {
        FileInputStream input = new FileInputStream(source);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new JSONArray(new String(output.toByteArray(), "UTF-8"));
        } finally {
            input.close();
        }
    }
}
