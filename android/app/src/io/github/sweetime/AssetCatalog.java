package io.github.sweetime;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Dictionary &amp; model profiles for the 「辞書・モデル切替」 screen (v3).
 *
 * <p>Pure Java (no Android imports) so it runs on a host JVM for
 * tools/asset_catalog_test.sh. Files are stored in the app's internal
 * storage: dictionaries under {@code files/dicts/}, models under
 * {@code files/models/}. The two profiles marked bundled are shipped inside
 * the APK (assets/system.dict and assets/zenzlite.swz) and copied out on
 * first run; the rest are downloaded from Hugging Face or imported from the
 * device. Dictionaries are read from DTT-JP/sweet-ime-lite-assets; models are
 * read from their own dedicated repositories in the SweetIME Lite collection
 * (DTT-JP/zenzlite-v3-xsmall-iq4xs, DTT-JP/zenzlite-v3-xsmall-q8wte,
 * DTT-JP/zenzlite-v3-sweetzenz-small-iq4xs).</p>
 *
 * <p>Manifest line format (pipe separated):<br>
 * {@code kind|id|title|fileName|assetName|bytes|sha256|bundled|detail|repo}</p>
 */
final class AssetCatalog {
    static final String KIND_DICT = "dict";
    static final String KIND_MODEL = "model";
    static final String MODEL_NONE_ID = "none";
    /** Bundled default profiles (assets/system.dict and assets/zenzlite.swz). */
    static final String DEFAULT_DICT_ID = "d7000";
    static final String DEFAULT_MODEL_ID = "xsmall192";
    static final String IMPORTED_PREFIX = "imported:";
    /** Hugging Face repository that holds the SWDICT02 dictionaries. */
    static final String HF_ASSETS_REPO = "DTT-JP/sweet-ime-lite-assets";
    /** Dedicated model repositories (SweetIME Lite collection). */
    static final String HF_MODEL_XSMALL_IQ4XS_REPO = "DTT-JP/zenzlite-v3-xsmall-iq4xs";
    static final String HF_MODEL_XSMALL_Q8WTE_REPO = "DTT-JP/zenzlite-v3-xsmall-q8wte";
    static final String HF_MODEL_SWEETZENZ_REPO = "DTT-JP/zenzlite-v3-sweetzenz-small-iq4xs";
    /** Hugging Face resolve base URL of the dictionary repository. */
    static final String HF_BASE = hfBase(HF_ASSETS_REPO);

    /** Hugging Face resolve base URL of a repository (owner/name). */
    static String hfBase(String repo) {
        return "https://huggingface.co/" + repo + "/resolve/main";
    }

    static final class Profile {
        final String kind;
        final String id;
        final String title;
        /** File name under files/dicts or files/models. */
        final String fileName;
        /** Asset name in the Hugging Face repository. */
        final String assetName;
        final long bytes;
        final String sha256;
        final boolean bundled;
        final String detail;
        /** Hugging Face repository (owner/name) that hosts this file. */
        final String repo;

        Profile(String kind, String id, String title, String fileName, String assetName,
                long bytes, String sha256, boolean bundled, String detail, String repo) {
            this.kind = kind;
            this.id = id;
            this.title = title;
            this.fileName = fileName;
            this.assetName = assetName;
            this.bytes = bytes;
            this.sha256 = sha256;
            this.bundled = bundled;
            this.detail = detail;
            this.repo = repo;
        }

        boolean isNone() {
            return MODEL_NONE_ID.equals(id);
        }

        boolean isDict() {
            return KIND_DICT.equals(kind);
        }

        /** The Hugging Face download URL for an optional profile. */
        String downloadUrl() {
            return hfBase(repo) + "/" + assetName;
        }

        /** Short label shown on the ケータイ設定 top row value. */
        String shortLabel() {
            if (isNone()) return "なし";
            switch (id) {
                case "d7000": return "標準";
                case "d5500": return "軽量";
                case "d4750": return "超軽量";
                case "xsmall192": return "標準";
                case "w3apf": return "最適化";
                case "q8wte": return "Q8";
                case "sweetzenz384": return "高精度";
                default: return title;
            }
        }

        String labelWithDetail() {
            if (detail == null || detail.isEmpty()) return title;
            return title + "（" + detail + "）";
        }
    }

    /**
     * The v3 (SWDICT02) profiles. Keep in sync with data/assets.json and the
     * files on Hugging Face: dictionaries in DTT-JP/sweet-ime-lite-assets and
     * models in their dedicated repositories (SweetIME Lite collection).
     */
    static final String MANIFEST = String.join("\n",
            "dict|d7000|標準 d7000|sw02_d7000_k1024r.dict|sw02_d7000_k1024r.dict|14175519|"
                    + "63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff|1|50.9万語・14.2MB|"
                    + HF_ASSETS_REPO,
            "dict|d5500|軽量 d5500|sw02_d5500_k1024r.dict|sw02_d5500_k1024r.dict|4839279|"
                    + "e9569190f8b50b790be9bfccf46ed911dbe88c2bd2dec4d5a4a3addfaf4d81ec|0|14.8万語・4.8MB|"
                    + HF_ASSETS_REPO,
            "dict|d4750|超軽量 d4750|sw02_d4750_k512.dict|sw02_d4750_k512.dict|2171528|"
                    + "857e91b4667ad148047b41ad557d61d19a5fafe3fa2287f1c8eca6f05ba03313|0|7.4万語・2.2MB|"
                    + HF_ASSETS_REPO,
            "model|none|なし（辞書のみ）|||0||1|辞書だけで変換・最速|",
            "model|xsmall192|標準 xsmall p192|v3_xsmall-iq4wte-p192.swz|v3_xsmall-iq4wte-p192.swz|12394176|"
                    + "735dbca22ef4f599c6c352a70c41e6aff7462b657847a83b7b40dec572ec201f|1|ZenzLite v2・12.4MB・71.0%|"
                    + HF_MODEL_XSMALL_IQ4XS_REPO,
            "model|w3apf|最適化 xsmall p192|v3_xsmall-iq4xs-p192-imatrix-w3apf.swz|"
                    + "v3_xsmall-iq4xs-p192-imatrix-w3apf.swz|12394176|"
                    + "1ded28da073b475bde65ab5f372d99c1162fd72de7b89ca29d64afe4416c87dc|0|"
                    + "同サイズ最適化・12.4MB・72.0%|" + HF_MODEL_XSMALL_IQ4XS_REPO,
            "model|q8wte|混合精度 xsmall p192|v3_xsmall-q8wte-p192.swz|v3_xsmall-q8wte-p192.swz|14026176|"
                    + "b699016dc90bbdea3da8368c0fc4eddbbf3e3b1051737f02dbb7e43bc7ccf8cf|0|"
                    + "Q8 wte・14.0MB・72.5%|" + HF_MODEL_XSMALL_Q8WTE_REPO,
            "model|sweetzenz384|高精度 sweetzenz p384|v3_sweetzenz-iq4wte-p384.swz|v3_sweetzenz-iq4wte-p384.swz|49399232|"
                    + "adf5f65358f61770080f8c2d3d2b20847cd9379f8d92a4e65b7851cf8fe29a08|0|49.4MB・81.5%|"
                    + HF_MODEL_SWEETZENZ_REPO);

    static final Profile[] PROFILES = parseManifest(MANIFEST);

    private AssetCatalog() {}

    /** Parses one manifest line; throws IllegalArgumentException when malformed. */
    static Profile parseLine(String line) {
        String[] f = line.split("\\|", -1);
        if (f.length != 10) {
            throw new IllegalArgumentException("manifest: expected 10 fields: " + line);
        }
        String kind = f[0];
        if (!KIND_DICT.equals(kind) && !KIND_MODEL.equals(kind)) {
            throw new IllegalArgumentException("manifest: unknown kind " + kind);
        }
        String id = f[1];
        if (id.isEmpty()) throw new IllegalArgumentException("manifest: empty id");
        boolean none = MODEL_NONE_ID.equals(id);
        if (KIND_MODEL.equals(kind) && none) {
            // 「モデルなし」 has no file, no checksum, no repository.
            return new Profile(kind, id, f[2], "", "", 0, "", true, f[8], "");
        }
        long bytes;
        try {
            bytes = Long.parseLong(f[5]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("manifest: bad bytes for " + id);
        }
        String sha = f[6].toLowerCase(java.util.Locale.ROOT);
        if (bytes <= 0 || !isSha256Hex(sha)) {
            throw new IllegalArgumentException("manifest: bad size/sha256 for " + id);
        }
        if (f[3].isEmpty() || f[4].isEmpty()) {
            throw new IllegalArgumentException("manifest: missing file for " + id);
        }
        String repo = f[9];
        if (repo.isEmpty() || !repo.contains("/")) {
            throw new IllegalArgumentException("manifest: missing repo for " + id);
        }
        return new Profile(kind, id, f[2], f[3], f[4], bytes, sha, "1".equals(f[7]), f[8], repo);
    }

    static Profile[] parseManifest(String text) {
        List<Profile> out = new ArrayList<>();
        Map<String, Boolean> ids = new LinkedHashMap<>();
        Map<String, Boolean> files = new LinkedHashMap<>();
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            Profile p = parseLine(line);
            if (ids.put(p.id, Boolean.TRUE) != null) {
                throw new IllegalArgumentException("manifest: duplicate id " + p.id);
            }
            if (!p.fileName.isEmpty() && files.put(p.kind + "/" + p.fileName, Boolean.TRUE) != null) {
                throw new IllegalArgumentException("manifest: duplicate file " + p.fileName);
            }
            out.add(p);
        }
        if (out.isEmpty()) throw new IllegalArgumentException("manifest: empty");
        return out.toArray(new Profile[0]);
    }

    static boolean isSha256Hex(String s) {
        if (s == null || s.length() != 64) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) return false;
        }
        return true;
    }

    static Profile byId(String id) {
        if (id == null) return null;
        for (Profile p : PROFILES) {
            if (p.id.equals(id)) return p;
        }
        return null;
    }

    static Profile[] ofKind(String kind) {
        List<Profile> out = new ArrayList<>();
        for (Profile p : PROFILES) {
            if (p.kind.equals(kind)) out.add(p);
        }
        return out.toArray(new Profile[0]);
    }

    static Profile defaultDict() {
        for (Profile p : ofKind(KIND_DICT)) {
            if (p.bundled) return p;
        }
        return ofKind(KIND_DICT)[0];
    }

    static Profile defaultModel() {
        for (Profile p : ofKind(KIND_MODEL)) {
            if (p.bundled && !p.isNone()) return p;
        }
        return byId(MODEL_NONE_ID);
    }

    /** Id for a user-imported file: {@code imported:<fileName>}. */
    static String importedId(String fileName) {
        return IMPORTED_PREFIX + fileName;
    }

    /** File name of an imported id, or null when the id is not imported. */
    static String importedName(String id) {
        if (id == null || !id.startsWith(IMPORTED_PREFIX)) return null;
        String name = id.substring(IMPORTED_PREFIX.length());
        if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.startsWith(".")) {
            return null;
        }
        return name;
    }

    static boolean isImportedId(String id) {
        return importedName(id) != null;
    }

    /** Whether a file name belongs to a catalog profile of this kind. */
    static boolean isCatalogFile(String kind, String fileName) {
        for (Profile p : ofKind(kind)) {
            if (p.fileName.equals(fileName)) return true;
        }
        return false;
    }

    /** SWDICT01 / SWDICT02 magic (first 8 bytes of a system dictionary). */
    static boolean looksLikeDict(byte[] head) {
        return startsWith(head, "SWDICT01") || startsWith(head, "SWDICT02");
    }

    /** SWZENZ01 / SWZENZ02 magic (first 8 bytes of a packed model). */
    static boolean looksLikeModel(byte[] head) {
        return startsWith(head, "SWZENZ01") || startsWith(head, "SWZENZ02");
    }

    private static boolean startsWith(byte[] head, String magic) {
        if (head == null || head.length < magic.length()) return false;
        byte[] want = magic.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < want.length; i++) {
            if (head[i] != want[i]) return false;
        }
        return true;
    }

    /** Makes a safe internal file name for an imported file. */
    static String importFileName(String kind, String displayName) {
        String ext = KIND_DICT.equals(kind) ? ".dict" : ".swz";
        String base = displayName == null ? "" : displayName;
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) base = base.substring(slash + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '_' || c == '-';
            sb.append(ok ? c : '_');
        }
        String name = sb.toString();
        while (name.startsWith(".")) name = name.substring(1);
        if (name.isEmpty() || name.equals(ext.substring(1))) {
            name = "imported" + ext;
        }
        if (!name.toLowerCase(java.util.Locale.ROOT).endsWith(ext)) {
            name = name + ext;
        }
        return "imported_" + name;
    }

    static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(Character.forDigit((b >> 4) & 0xf, 16));
            sb.append(Character.forDigit(b & 0xf, 16));
        }
        return sb.toString();
    }

    static String sha256Hex(byte[] data) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** "14.2 MB" style label. */
    static String sizeLabel(long bytes) {
        if (bytes >= 1_000_000L) {
            return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1_000_000.0);
        }
        if (bytes >= 1000L) {
            return String.format(java.util.Locale.ROOT, "%.0f KB", bytes / 1000.0);
        }
        return bytes + " B";
    }
}
