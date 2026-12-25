package io.github.sweetime;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * Host-JVM test of AssetCatalog (the v3 「辞書・モデル切替」 profile manifest,
 * SHA-256, magic checks and import file names). Run with tools/asset_catalog_test.sh.
 */
public final class AssetCatalogTest {
    private static int checks;

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) throw new AssertionError("FAILED: " + what);
    }

    private static void eq(Object a, Object b, String what) {
        check(a == null ? b == null : a.equals(b), what + " (got " + a + ", want " + b + ")");
    }

    public static void main(String[] args) {
        // --- manifest shape -------------------------------------------------
        AssetCatalog.Profile[] all = AssetCatalog.parseManifest(AssetCatalog.MANIFEST);
        eq(all.length, 8, "profile count");
        Set<String> ids = new HashSet<>();
        Set<String> files = new HashSet<>();
        for (AssetCatalog.Profile p : all) {
            check(ids.add(p.id), "unique id " + p.id);
            if (!p.isNone()) {
                check(files.add(p.kind + "/" + p.fileName), "unique file " + p.fileName);
                check(p.bytes > 0, "bytes > 0 for " + p.id);
                check(AssetCatalog.isSha256Hex(p.sha256), "sha256 hex for " + p.id);
                check(p.sha256.equals(p.sha256.toLowerCase(java.util.Locale.ROOT)), "sha lowercase " + p.id);
                check(p.repo.contains("/"), "repo for " + p.id);
                check(p.downloadUrl().equals(AssetCatalog.hfBase(p.repo) + "/" + p.assetName),
                        "HF url for " + p.id);
                check(p.downloadUrl().startsWith("https://huggingface.co/" + p.repo + "/resolve/main/"),
                        "HF url base for " + p.id);
                check(p.downloadUrl().endsWith("/" + p.assetName), "HF url asset name " + p.id);
            }
        }
        // v3 profiles from the brief
        AssetCatalog.Profile d7000 = AssetCatalog.byId("d7000");
        eq(d7000.kind, "dict", "d7000 kind");
        eq(d7000.fileName, "sw02_d7000_k1024r.dict", "d7000 file");
        eq(d7000.bytes, 14175519L, "d7000 bytes");
        eq(d7000.sha256, "63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff", "d7000 sha");
        check(d7000.bundled, "d7000 bundled");
        eq(d7000.repo, AssetCatalog.HF_ASSETS_REPO, "d7000 repo");
        eq(d7000.repo, "DTT-JP/sweet-ime-lite-assets", "d7000 repo id");
        eq(d7000.downloadUrl(),
                "https://huggingface.co/DTT-JP/sweet-ime-lite-assets/resolve/main/sw02_d7000_k1024r.dict",
                "d7000 url");
        eq(AssetCatalog.byId("d5500").repo, AssetCatalog.HF_ASSETS_REPO, "d5500 repo");
        eq(AssetCatalog.byId("d4750").repo, AssetCatalog.HF_ASSETS_REPO, "d4750 repo");
        for (AssetCatalog.Profile dict : AssetCatalog.ofKind("dict")) {
            check(dict.downloadUrl().startsWith(AssetCatalog.HF_BASE + "/"), "dict url base " + dict.id);
        }
        eq(AssetCatalog.byId("d5500").bytes, 4839279L, "d5500 bytes");
        eq(AssetCatalog.byId("d5500").sha256,
                "e9569190f8b50b790be9bfccf46ed911dbe88c2bd2dec4d5a4a3addfaf4d81ec", "d5500 sha");
        check(!AssetCatalog.byId("d5500").bundled, "d5500 optional");
        eq(AssetCatalog.byId("d4750").fileName, "sw02_d4750_k512.dict", "d4750 file");
        eq(AssetCatalog.byId("d4750").bytes, 2171528L, "d4750 bytes");
        eq(AssetCatalog.byId("d4750").sha256,
                "857e91b4667ad148047b41ad557d61d19a5fafe3fa2287f1c8eca6f05ba03313", "d4750 sha");

        AssetCatalog.Profile none = AssetCatalog.byId("none");
        check(none != null && none.isNone() && !none.isDict(), "none profile");
        eq(none.fileName, "", "none has no file");
        eq(none.repo, "", "none has no repo");
        AssetCatalog.Profile x192 = AssetCatalog.byId("xsmall192");
        eq(x192.kind, "model", "xsmall192 kind");
        eq(x192.fileName, "v3_xsmall-iq4wte-p192.swz", "xsmall192 file");
        eq(x192.bytes, 12394176L, "xsmall192 bytes");
        eq(x192.sha256, "735dbca22ef4f599c6c352a70c41e6aff7462b657847a83b7b40dec572ec201f", "xsmall192 sha");
        check(x192.bundled, "xsmall192 bundled");
        eq(x192.repo, AssetCatalog.HF_MODEL_XSMALL_IQ4XS_REPO, "xsmall192 repo");
        eq(x192.downloadUrl(),
                "https://huggingface.co/DTT-JP/zenzlite-v3-xsmall-iq4xs/resolve/main/"
                        + "v3_xsmall-iq4wte-p192.swz", "xsmall192 url");
        AssetCatalog.Profile w3apf = AssetCatalog.byId("w3apf");
        check(w3apf != null, "w3apf profile exists");
        eq(w3apf.kind, "model", "w3apf kind");
        eq(w3apf.fileName, "v3_xsmall-iq4xs-p192-imatrix-w3apf.swz", "w3apf file");
        eq(w3apf.bytes, 12394176L, "w3apf bytes");
        eq(w3apf.sha256, "1ded28da073b475bde65ab5f372d99c1162fd72de7b89ca29d64afe4416c87dc", "w3apf sha");
        check(!w3apf.bundled, "w3apf optional (same-size drop-in, not bundled)");
        eq(w3apf.repo, AssetCatalog.HF_MODEL_XSMALL_IQ4XS_REPO, "w3apf repo");
        eq(w3apf.downloadUrl(),
                "https://huggingface.co/DTT-JP/zenzlite-v3-xsmall-iq4xs/resolve/main/"
                        + "v3_xsmall-iq4xs-p192-imatrix-w3apf.swz", "w3apf url");
        check(w3apf.detail.contains("72.0%"), "w3apf detail score");
        AssetCatalog.Profile q8wte = AssetCatalog.byId("q8wte");
        check(q8wte != null, "q8wte profile exists");
        eq(q8wte.kind, "model", "q8wte kind");
        eq(q8wte.fileName, "v3_xsmall-q8wte-p192.swz", "q8wte file");
        eq(q8wte.bytes, 14026176L, "q8wte bytes");
        eq(q8wte.sha256, "b699016dc90bbdea3da8368c0fc4eddbbf3e3b1051737f02dbb7e43bc7ccf8cf", "q8wte sha");
        check(!q8wte.bundled, "q8wte optional");
        eq(q8wte.repo, AssetCatalog.HF_MODEL_XSMALL_Q8WTE_REPO, "q8wte repo");
        eq(q8wte.downloadUrl(),
                "https://huggingface.co/DTT-JP/zenzlite-v3-xsmall-q8wte/resolve/main/"
                        + "v3_xsmall-q8wte-p192.swz", "q8wte url");
        check(q8wte.detail.contains("72.5%"), "q8wte detail score");
        AssetCatalog.Profile sz = AssetCatalog.byId("sweetzenz384");
        eq(sz.fileName, "v3_sweetzenz-iq4wte-p384.swz", "sweetzenz file");
        eq(sz.bytes, 49399232L, "sweetzenz bytes");
        check(!sz.bundled, "sweetzenz optional (not bundled in the APK)");
        eq(sz.repo, AssetCatalog.HF_MODEL_SWEETZENZ_REPO, "sweetzenz repo");
        eq(sz.repo, "DTT-JP/zenzlite-v3-sweetzenz-small-iq4xs", "sweetzenz repo id");
        eq(sz.downloadUrl(),
                "https://huggingface.co/DTT-JP/zenzlite-v3-sweetzenz-small-iq4xs/resolve/main/"
                        + "v3_sweetzenz-iq4wte-p384.swz", "sweetzenz url");

        eq(AssetCatalog.defaultDict().id, "d7000", "default dict");
        eq(AssetCatalog.defaultModel().id, "xsmall192", "default model");
        eq(AssetCatalog.defaultModel().id, AssetCatalog.DEFAULT_MODEL_ID, "DEFAULT_MODEL_ID");
        eq(AssetCatalog.defaultDict().id, AssetCatalog.DEFAULT_DICT_ID, "DEFAULT_DICT_ID");

        eq(AssetCatalog.ofKind("dict").length, 3, "dict profiles");
        eq(AssetCatalog.ofKind("model").length, 5, "model profiles");
        check(AssetCatalog.isCatalogFile("dict", "sw02_d7000_k1024r.dict"), "catalog dict file");
        check(!AssetCatalog.isCatalogFile("model", "sw02_d7000_k1024r.dict"), "wrong kind file");
        check(AssetCatalog.isCatalogFile("model", "v3_xsmall-iq4wte-p192.swz"), "catalog model file");

        // --- manifest parsing errors ---------------------------------------
        boolean threw = false;
        try {
            AssetCatalog.parseLine("dict|a|b");
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "short line rejected");
        threw = false;
        try {
            AssetCatalog.parseManifest("dict|a|A|x.dict|x.dict|10|zz|0|d|DTT-JP/sweet-ime-lite-assets");
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "bad sha rejected");
        threw = false;
        try {
            AssetCatalog.parseManifest(
                    "dict|a|A|x.dict|x.dict|10|"
                            + "63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff|0|d|");
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "missing repo rejected");
        threw = false;
        try {
            AssetCatalog.parseManifest(
                    "dict|a|A|x.dict|x.dict|10|"
                            + "63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff|0|d|DTT-JP/sweet-ime-lite-assets\n"
                            + "dict|a|B|y.dict|y.dict|10|"
                            + "63db32c52c79bf8781744933cfb388a2f906106d829c675c7a83f1a00b9891ff|0|d|DTT-JP/sweet-ime-lite-assets");
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw, "duplicate id rejected");
        // Comments and blank lines are ignored.
        eq(AssetCatalog.parseManifest("# comment\n\n" + AssetCatalog.MANIFEST).length, 8, "comments skipped");

        // --- magic checks ---------------------------------------------------
        check(AssetCatalog.looksLikeDict("SWDICT01".getBytes(StandardCharsets.US_ASCII)), "SWDICT01");
        check(AssetCatalog.looksLikeDict("SWDICT02".getBytes(StandardCharsets.US_ASCII)), "SWDICT02");
        check(!AssetCatalog.looksLikeDict("SWDICT03".getBytes(StandardCharsets.US_ASCII)), "SWDICT03 rejected");
        check(!AssetCatalog.looksLikeDict("SWLEX001".getBytes(StandardCharsets.US_ASCII)), "lexicon rejected");
        check(!AssetCatalog.looksLikeDict(new byte[4]), "short head rejected");
        check(AssetCatalog.looksLikeModel("SWZENZ02".getBytes(StandardCharsets.US_ASCII)), "SWZENZ02");
        check(AssetCatalog.looksLikeModel("SWZENZ01".getBytes(StandardCharsets.US_ASCII)), "SWZENZ01");
        check(!AssetCatalog.looksLikeModel("SWZL0001".getBytes(StandardCharsets.US_ASCII)), "old PMI rejected");
        check(!AssetCatalog.looksLikeModel("garbage!".getBytes(StandardCharsets.US_ASCII)), "garbage rejected");
        check(!AssetCatalog.looksLikeModel(new byte[0]), "empty head rejected");

        // --- imported ids & file names ---------------------------------------
        eq(AssetCatalog.importedId("my.dict"), "imported:my.dict", "imported id");
        eq(AssetCatalog.importedName("imported:my.dict"), "my.dict", "imported name");
        eq(AssetCatalog.importedName("imported:../etc/passwd"), null, "path traversal rejected");
        eq(AssetCatalog.importedName("imported:.hidden"), null, "hidden rejected");
        eq(AssetCatalog.importedName("d7000"), null, "catalog id is not imported");
        check(AssetCatalog.isImportedId("imported:x.swz"), "isImportedId");
        eq(AssetCatalog.importFileName("dict", "my dict!.dict"), "imported_my_dict_.dict", "dict import name");
        eq(AssetCatalog.importFileName("model", "C:\\Users\\a\\model.swz"), "imported_model.swz",
                "model import name strips path");
        eq(AssetCatalog.importFileName("dict", "dictionary"), "imported_dictionary.dict", "ext added");
        eq(AssetCatalog.importFileName("model", ""), "imported_imported.swz", "empty model name");
        eq(AssetCatalog.importFileName("dict", "a/b/c.dict"), "imported_c.dict", "path stripped");

        // --- sha256 & sizes -------------------------------------------------
        eq(AssetCatalog.sha256Hex("" .getBytes(StandardCharsets.US_ASCII)),
                "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", "sha256 empty");
        eq(AssetCatalog.sha256Hex("abc".getBytes(StandardCharsets.US_ASCII)),
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "sha256 abc");
        eq(AssetCatalog.hex(new byte[] {0x00, 0x0f, (byte) 0xa0, (byte) 0xff}), "000fa0ff", "hex");
        eq(AssetCatalog.sizeLabel(14175519L), "14.2 MB", "size MB");
        eq(AssetCatalog.sizeLabel(2171528L), "2.2 MB", "size 2.2 MB");
        eq(AssetCatalog.sizeLabel(49399232L), "49.4 MB", "size 49.4 MB");
        eq(AssetCatalog.sizeLabel(500L), "500 B", "size bytes");

        // --- short labels ---------------------------------------------------
        eq(AssetCatalog.byId("d7000").shortLabel(), "標準", "d7000 label");
        eq(AssetCatalog.byId("d5500").shortLabel(), "軽量", "d5500 label");
        eq(AssetCatalog.byId("d4750").shortLabel(), "超軽量", "d4750 label");
        eq(x192.shortLabel(), "標準", "xsmall192 label");
        eq(w3apf.shortLabel(), "最適化", "w3apf label");
        eq(q8wte.shortLabel(), "Q8", "q8wte label");
        eq(sz.shortLabel(), "高精度", "sweetzenz label");
        eq(none.shortLabel(), "なし", "none label");
        check(d7000.labelWithDetail().contains("50.9万語"), "detail in label");
        check(x192.labelWithDetail().contains("ZenzLite v2"), "xsmall label mentions ZenzLite v2");

        System.out.println("AssetCatalogTest OK: " + checks + " checks passed");
    }
}
