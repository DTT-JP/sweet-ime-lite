package io.github.sweetime;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Storage and switching of the v3 dictionary / model files (「辞書・モデル切替」).
 *
 * <ul>
 *   <li>Bundled defaults live in the APK as assets/system.dict (SWDICT02
 *       sw02_d7000_k1024r) and assets/zenzlite.swz (v3_xsmall-iq4wte-p192) and
 *       are copied once per app update into {@code files/dicts/} and
 *       {@code files/models/}.</li>
 *   <li>Optional profiles download from Hugging Face (dictionaries from
 *       DTT-JP/sweet-ime-lite-assets, models from their dedicated model
 *       repositories) with SHA-256 verification, or are imported from the
 *       device.</li>
 *   <li>The chosen profile ids are saved in SharedPreferences and applied to
 *       the native engine immediately with {@link Native#switchAssets}.</li>
 * </ul>
 */
final class AssetStore {
    interface Progress {
        /** Called on the calling (background) thread. */
        void onProgress(int percent, String line);
    }

    /** Result of reading/validating the saved selection. */
    static final class Selection {
        String dictId;
        File dict;
        String modelId;
        /** null when the model is 「なし」. */
        File model;
        /** Non-empty when a missing file was replaced by the bundled default. */
        String note = "";
    }

    static final class ImportResult {
        String id;
        String error;
    }

    private AssetStore() {}

    static File dictsDir(Context c) {
        return new File(c.getFilesDir(), "dicts");
    }

    static File modelsDir(Context c) {
        return new File(c.getFilesDir(), "models");
    }

    static File fileFor(Context c, AssetCatalog.Profile p) {
        File dir = p.isDict() ? dictsDir(c) : modelsDir(c);
        return new File(dir, p.fileName);
    }

    static String activeDictId(Context c) {
        String id = Prefs.keyboard(c).getString(Prefs.ASSET_DICT_ID, AssetCatalog.DEFAULT_DICT_ID);
        return id == null ? AssetCatalog.DEFAULT_DICT_ID : id;
    }

    static String activeModelId(Context c) {
        String id = Prefs.keyboard(c).getString(Prefs.ASSET_MODEL_ID, AssetCatalog.DEFAULT_MODEL_ID);
        return id == null ? AssetCatalog.DEFAULT_MODEL_ID : id;
    }

    static void saveActiveIds(Context c, String dictId, String modelId) {
        Prefs.keyboard(c).edit()
                .putString(Prefs.ASSET_DICT_ID, dictId)
                .putString(Prefs.ASSET_MODEL_ID, modelId)
                .apply();
    }

    // ---- Bundled defaults out of the APK -----------------------------------

    /** Copies the bundled default dictionary and model once per app update. */
    static String ensureBundled(Context c) {
        File dict = fileFor(c, AssetCatalog.defaultDict());
        File model = fileFor(c, AssetCatalog.defaultModel());
        File stamp = new File(c.getFilesDir(), "bundled-assets.stamp");
        String want = stampValue(c);
        if (dict.isFile() && model.isFile() && stamp.isFile()
                && want.equals(readSmall(stamp))) {
            return null;
        }
        try {
            copyAsset(c, "system.dict", dict);
            copyAsset(c, "zenzlite.swz", model);
            writeSmall(stamp, want);
            // Remove the old v2 copies (files/system.dict, files/zenzlite.swz).
            new File(c.getFilesDir(), "system.dict").delete();
            new File(c.getFilesDir(), "system.dict.tmp").delete();
            new File(c.getFilesDir(), "system.dict.version").delete();
            new File(c.getFilesDir(), "zenzlite.swz").delete();
            return null;
        } catch (IOException e) {
            return "同梱の辞書・モデルを展開できませんでした: " + e.getMessage();
        }
    }

    private static String stampValue(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName + "/" + pi.lastUpdateTime + "/v3";
        } catch (Exception e) {
            return "v3";
        }
    }

    private static void copyAsset(Context c, String assetName, File dest) throws IOException {
        File dir = dest.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("mkdirs failed: " + dir);
        }
        File tmp = new File(dest.getPath() + ".part");
        try {
            try (InputStream in = c.getAssets().open(assetName);
                 OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            if (dest.exists() && !dest.delete()) {
                throw new IOException("cannot replace " + dest.getName());
            }
            if (!tmp.renameTo(dest)) throw new IOException("rename failed: " + dest.getName());
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    private static String readSmall(File f) {
        try {
            byte[] b = Files.readAllBytes(f.toPath());
            return new String(b, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static void writeSmall(File f, String text) throws IOException {
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    // ---- Resolving the saved selection --------------------------------------

    /** File of a dictionary id (catalog or imported), or null when missing. */
    static File resolveDict(Context c, String id) {
        if (id == null) return null;
        AssetCatalog.Profile p = AssetCatalog.byId(id);
        if (p != null) {
            if (!p.isDict()) return null;
            File f = fileFor(c, p);
            return f.isFile() ? f : null;
        }
        String name = AssetCatalog.importedName(id);
        if (name == null) return null;
        File f = new File(dictsDir(c), name);
        return f.isFile() ? f : null;
    }

    /** File of a model id; null for 「なし」 or when the file is missing. */
    static File resolveModel(Context c, String id) {
        if (id == null || AssetCatalog.MODEL_NONE_ID.equals(id)) return null;
        AssetCatalog.Profile p = AssetCatalog.byId(id);
        if (p != null) {
            if (p.isDict() || p.isNone()) return null;
            File f = fileFor(c, p);
            return f.isFile() ? f : null;
        }
        String name = AssetCatalog.importedName(id);
        if (name == null) return null;
        File f = new File(modelsDir(c), name);
        return f.isFile() ? f : null;
    }

    /**
     * The saved selection, validated against the files on disk. A missing
     * file falls back to the bundled default (and saves that fallback), so the
     * keyboard never sits on a broken profile.
     */
    static Selection currentSelection(Context c) {
        ensureBundled(c);
        Selection s = new Selection();
        String dictId = activeDictId(c);
        File dict = resolveDict(c, dictId);
        if (dict == null) {
            AssetCatalog.Profile def = AssetCatalog.defaultDict();
            File f = fileFor(c, def);
            if (f.isFile()) {
                s.note = "選択中の辞書が見つからないため、標準に戻しました";
                dictId = def.id;
                dict = f;
            }
        }
        s.dictId = dictId;
        s.dict = dict;

        String modelId = activeModelId(c);
        File model = null;
        if (!AssetCatalog.MODEL_NONE_ID.equals(modelId)) {
            model = resolveModel(c, modelId);
            if (model == null) {
                AssetCatalog.Profile def = AssetCatalog.defaultModel();
                File f = fileFor(c, def);
                if (f.isFile()) {
                    if (s.note.isEmpty()) {
                        s.note = "選択中のモデルが見つからないため、標準に戻しました";
                    }
                    modelId = def.id;
                    model = f;
                } else {
                    modelId = AssetCatalog.MODEL_NONE_ID;
                    model = null;
                }
            }
        }
        s.modelId = modelId;
        s.model = model;
        if (!s.dictId.equals(activeDictId(c)) || !s.modelId.equals(activeModelId(c))) {
            saveActiveIds(c, s.dictId, s.modelId);
        }
        return s;
    }

    /** Whether the file for a profile is currently available on disk. */
    static boolean isAvailable(Context c, AssetCatalog.Profile p) {
        if (p.isNone()) return true;
        return fileFor(c, p).isFile();
    }

    private static boolean isPresent(Context c, String id) {
        if (AssetCatalog.MODEL_NONE_ID.equals(id)) return true;
        AssetCatalog.Profile p = AssetCatalog.byId(id);
        if (p != null) return isAvailable(c, p);
        return resolveDict(c, id) != null || resolveModel(c, id) != null;
    }

    // ---- Applying a selection to the native engine --------------------------

    /**
     * Switches the dictionary and model right away.
     *
     * @return empty string on success, or a Japanese status message on error /
     *         fallback. On fallback (the model could not be loaded) the
     *         dictionary is active without a reranker and the saved model id
     *         becomes 「なし」.
     */
    static String applySelection(Context c, String dictId, String modelId) {
        String bundledError = ensureBundled(c);
        if (bundledError != null) return bundledError;


        String note = "";
        File dict = resolveDict(c, dictId);
        if (dict == null) {
            AssetCatalog.Profile def = AssetCatalog.defaultDict();
            File f = fileFor(c, def);
            if (f.isFile()) {
                dictId = def.id;
                dict = f;
                note = "辞書が見つからないため標準に戻しました。";
            } else {
                return "辞書ファイルが見つかりません: " + dictId;
            }
        }
        File model = null;
        if (!AssetCatalog.MODEL_NONE_ID.equals(modelId)) {
            model = resolveModel(c, modelId);
            if (model == null) {
                AssetCatalog.Profile def = AssetCatalog.defaultModel();
                File f = fileFor(c, def);
                if (f.isFile()) {
                    modelId = def.id;
                    model = f;
                    note = "モデルが見つからないため標準に戻しました。";
                } else {
                    modelId = AssetCatalog.MODEL_NONE_ID;
                    model = null;
                }
            }
        }
        String status = Native.switchAssets(
                dict.getAbsolutePath(), model == null ? "" : model.getAbsolutePath(),
                c.getFilesDir().getAbsolutePath());
        if (status == null) return "切替に失敗しました（応答なし）";
        String[] f = status.split("\u001f", -1);
        String result = f[0];
        String message = f.length >= 5 ? f[4] : "";
        if ("OK".equals(result)) {
            saveActiveIds(c, dictId, modelId);
            if (!note.isEmpty()) return note + "新しい設定で動いています";
            return "";
        }
        if ("FALLBACK".equals(result)) {
            // Dictionary is active without a reranker: record 「なし」 so the
            // next start does not retry the broken model.
            saveActiveIds(c, dictId, AssetCatalog.MODEL_NONE_ID);
            return message.isEmpty() ? "モデルを読み込めませんでした。辞書のみで動きます" : message;
        }
        return message.isEmpty() ? "辞書を読み込めませんでした" : message;
    }

    // ---- Download from Hugging Face -----------------------------------------

    /**
     * Downloads an optional profile from the Hugging Face assets repository
     * with progress and SHA-256 verification. Returns null on success or a
     * Japanese error message. Call from a background thread.
     */
    static String downloadProfile(Context c, AssetCatalog.Profile p, Progress progress) {
        if (p.isNone() || p.bundled) return "この項目はダウンロード不要です";
        HttpURLConnection conn = null;
        File dest = fileFor(c, p);
        File dir = dest.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) {
            return "保存先を作れませんでした";
        }
        File tmp = new File(dest.getPath() + ".part");
        try {
            URL url = new URL(p.downloadUrl());
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", "SweetIME-Lite-Android");
            int code = conn.getResponseCode();
            if (code == 404) {
                return "ファイルがまだアップロードされていません（HTTP 404）";
            }
            if (code != 200) {
                return "ダウンロードできませんでした（HTTP " + code + "）";
            }
            long total = conn.getContentLengthLong();
            if (total <= 0) total = p.bytes;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long done = 0;
            int lastPercent = -1;
            byte[] buf = new byte[256 * 1024];
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new FileOutputStream(tmp)) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    done += n;
                    int percent = total > 0 ? (int) Math.min(100, done * 100 / total) : -1;
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        if (progress != null) {
                            progress.onProgress(percent, "ダウンロード中… "
                                    + (percent >= 0 ? percent + "% " : "")
                                    + "(" + AssetCatalog.sizeLabel(done) + " / "
                                    + AssetCatalog.sizeLabel(total) + ")");
                        }
                    }
                }
            }
            if (done != p.bytes) {
                return "ファイルの大きさが一致しません（" + done + " / " + p.bytes + " バイト）";
            }
            String got = AssetCatalog.hex(md.digest());
            if (!got.equals(p.sha256)) {
                return "SHA-256 が一致しませんでした（取得したファイルが壊れているか別物です）";
            }
            if (dest.exists() && !dest.delete()) return "古いファイルを置き換えられませんでした";
            if (!tmp.renameTo(dest)) return "ファイルを保存できませんでした";
            return null;
        } catch (java.net.SocketTimeoutException e) {
            return "タイムアウトしました（オフラインか接続が遅すぎます）";
        } catch (java.net.UnknownHostException e) {
            return "オフラインのようです（Hugging Face に接続できません）";
        } catch (java.io.IOException e) {
            return "ダウンロードできませんでした: " + e.getMessage();
        } catch (Exception e) {
            return "ダウンロードに失敗しました: " + e.getClass().getSimpleName();
        } finally {
            if (conn != null) conn.disconnect();
            if (tmp.exists()) tmp.delete();
        }
    }

    // ---- Import from the device ---------------------------------------------

    /**
     * Imports a dictionary (.dict) or model (.swz) chosen with
     * ACTION_OPEN_DOCUMENT. The magic bytes are checked before the file is
     * written to files/dicts or files/models. Call from a background thread.
     */
    static ImportResult importUri(Context c, String kind, ContentResolver cr, Uri uri,
                                  String displayName) {
        ImportResult r = new ImportResult();
        boolean dict = AssetCatalog.KIND_DICT.equals(kind);
        File dir = dict ? dictsDir(c) : modelsDir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            r.error = "保存先を作れませんでした";
            return r;
        }
        String fileName = AssetCatalog.importFileName(kind, displayName);
        File dest = new File(dir, fileName);
        File tmp = new File(dest.getPath() + ".part");
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) {
                r.error = "ファイルを開けませんでした";
                return r;
            }
            byte[] head = new byte[8];
            int got = 0;
            while (got < head.length) {
                int n = in.read(head, got, head.length - got);
                if (n < 0) break;
                got += n;
            }
            byte[] first = Arrays.copyOf(head, got);
            boolean ok = dict ? AssetCatalog.looksLikeDict(first) : AssetCatalog.looksLikeModel(first);
            if (!ok) {
                r.error = dict
                        ? "辞書ファイルではありません（SWDICT01 / SWDICT02 が必要です）"
                        : "モデルファイルではありません（SWZENZ02 が必要です）";
                return r;
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            long total = 0;
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(first);
                md.update(first);
                total += first.length;
                byte[] buf = new byte[256 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    total += n;
                    if (total > 300L * 1024 * 1024) {
                        r.error = "ファイルが大きすぎます";
                        return r;
                    }
                }
            }
            if (dest.exists() && !dest.delete()) {
                r.error = "同じ名前のファイルを置き換えられませんでした";
                return r;
            }
            if (!tmp.renameTo(dest)) {
                r.error = "ファイルを保存できませんでした";
                return r;
            }
            r.id = AssetCatalog.importedId(fileName);
            return r;
        } catch (IOException e) {
            r.error = "読み込めませんでした: " + e.getMessage();
            return r;
        } catch (Exception e) {
            r.error = "読み込めませんでした: " + e.getClass().getSimpleName();
            return r;
        } finally {
            if (tmp.exists()) tmp.delete();
        }
    }

    /** Files in files/dicts (or files/models) that are not catalog profiles. */
    static List<File> listImported(Context c, String kind) {
        List<File> out = new ArrayList<>();
        File dir = AssetCatalog.KIND_DICT.equals(kind) ? dictsDir(c) : modelsDir(c);
        File[] files = dir.listFiles();
        if (files == null) return out;
        Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : files) {
            String name = f.getName();
            if (!f.isFile() || name.startsWith(".") || name.endsWith(".part")) continue;
            if (AssetCatalog.isCatalogFile(kind, name)) continue;
            out.add(f);
        }
        return out;
    }

    /**
     * Deletes an optional (non-bundled) dictionary or model file. When it is
     * the active one, the bundled default is applied first.
     */
    static String deleteOptional(Context c, String kind, String id) {
        AssetCatalog.Profile p = AssetCatalog.byId(id);
        if (p != null && p.bundled) return "同梱の既定ファイルは削除できません";
        if (p != null && p.isNone()) return "削除するファイルがありません";
        File f = p != null ? fileFor(c, p) : null;
        if (f == null) {
            String name = AssetCatalog.importedName(id);
            if (name == null) return "削除対象がありません";
            f = new File(AssetCatalog.KIND_DICT.equals(kind) ? dictsDir(c) : modelsDir(c), name);
        }
        if (!f.isFile()) return "ファイルが見つかりません";
        boolean dict = AssetCatalog.KIND_DICT.equals(kind);
        if (dict && id.equals(activeDictId(c))) {
            String err = applySelection(c, AssetCatalog.defaultDict().id, activeModelId(c));
            if (!err.isEmpty()) return err;
        } else if (!dict && id.equals(activeModelId(c))) {
            String err = applySelection(c, activeDictId(c), AssetCatalog.defaultModel().id);
            if (!err.isEmpty()) return err;
        }
        if (!f.delete()) return "削除できませんでした";
        return "";
    }

    /** One 8-byte read for the settings screen's diagnostics. */
    static byte[] readHead(File f) {
        byte[] head = new byte[8];
        try (InputStream in = new FileInputStream(f)) {
            int got = 0;
            while (got < head.length) {
                int n = in.read(head, got, head.length - got);
                if (n < 0) break;
                got += n;
            }
            if (got < head.length) return Arrays.copyOf(head, got);
            return head;
        } catch (IOException e) {
            return new byte[0];
        }
    }
}
