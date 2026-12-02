// SPDX-License-Identifier: GPL-3.0-only
// Run from repository root: java tools/PublishContentSource.java VERSION NAME MIN_APP "notes"
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.*;
import java.util.*;

class PublishContentSource {
    static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t") + "\"";
    }
    static String hash(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    static void write(Path file, byte[] bytes) throws Exception { Files.createDirectories(file.getParent()); Files.write(file, bytes); }
    public static void main(String[] args) throws Exception {
        Path base = Path.of("").toAbsolutePath();
        Path assets = base.resolve("kotlin-tv/mobile/src/main/assets");
        if (!Files.isRegularFile(assets.resolve("playback-portable-sign.js"))) throw new IllegalStateException("Run from shandian-video repository root");
        Path secret = base.resolve("local-secrets/content-source-signing.pk8");
        Path publicFile = assets.resolve("content-source/public-key.der");
        if (args.length == 1 && args[0].equals("--init")) {
            if (Files.exists(secret) || Files.exists(publicFile)) throw new IllegalStateException("Signing identity already exists; never replace it for an existing app");
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA"); generator.initialize(3072);
            KeyPair pair = generator.generateKeyPair();
            write(secret, pair.getPrivate().getEncoded()); write(publicFile, pair.getPublic().getEncoded());
            System.out.println("Created local signing identity. Keep local-secrets private and back it up separately."); return;
        }
        if (args.length != 4) throw new IllegalArgumentException("Usage: java tools/PublishContentSource.java VERSION NAME MIN_APP NOTES");
        long version = Long.parseLong(args[0]); int minimum = Integer.parseInt(args[2]);
        if (version <= 0 || minimum < 25) throw new IllegalArgumentException("Invalid version/minimum app code");
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(secret)));
        byte[] config = Files.readAllBytes(assets.resolve("content-source/config.json"));
        byte[] script = Files.readAllBytes(assets.resolve("playback-portable-sign.js"));
        if (config.length > 65536 || script.length > 2097152) throw new IllegalArgumentException("Bundle exceeds app limits");
        String path = "content-source/releases/" + version + "/";
        String manifest = "{\n  \"schema\": 1,\n  \"versionCode\": " + version + ",\n  \"versionName\": " + quote(args[1])
            + ",\n  \"minAppCode\": " + minimum + ",\n  \"notes\": " + quote(args[3])
            + ",\n  \"config\": " + quote(path + "config.json") + ",\n  \"script\": " + quote(path + "signer.js")
            + ",\n  \"configSha256\": " + quote(hash(config)) + ",\n  \"scriptSha256\": " + quote(hash(script)) + "\n}\n";
        byte[] bytes = manifest.getBytes(StandardCharsets.UTF_8);
        Signature signing = Signature.getInstance("SHA256withRSA"); signing.initSign(key); signing.update(bytes); byte[] sig = signing.sign();
        Signature verifying = Signature.getInstance("SHA256withRSA");
        verifying.initVerify(KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Files.readAllBytes(publicFile))));
        verifying.update(bytes); if (!verifying.verify(sig)) throw new IllegalStateException("Private key does not match the APK public key");
        Path release = base.resolve(path);
        if (Files.exists(release.resolve("manifest.json")) && !Arrays.equals(bytes, Files.readAllBytes(release.resolve("manifest.json"))))
            throw new IllegalStateException("Version already published. Increase VERSION; never overwrite a release");
        write(release.resolve("config.json"), config); write(release.resolve("signer.js"), script);
        write(release.resolve("manifest.json"), bytes); write(release.resolve("manifest.sig"), sig);
        write(base.resolve("content-source/stable/manifest.json"), bytes); write(base.resolve("content-source/stable/manifest.sig"), sig);
        // APK assets describe the exact source shipped in the next APK.
        write(assets.resolve("content-source/manifest.json"), bytes); write(assets.resolve("content-source/manifest.sig"), sig);
        System.out.println("Prepared and signature-verified content source " + args[1] + ". Commit content-source/ and APK assets, then push main.");
    }
}
