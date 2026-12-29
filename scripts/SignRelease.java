import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Lists the checksums of all packages in a folder and signs the list, so that the apps accept them as updates.
 *
 * Run it from the root of the project: java scripts/SignRelease.java <folder>
 *
 * It uses a key of its own, which every version since 0.15.0 knows. The Android app is signed with another one.
 */
class SignRelease {
    public static void main(String[] args) throws Exception {
        var folder = Path.of(args[0]);
        var keyFile = Path.of(System.getProperty("user.home"), ".magcrop", "updates.keystore");
        // It began as a debug key, and all of those have this password. What protects it is that the file stays private.
        var password = "android".toCharArray();
        var store = KeyStore.getInstance(keyFile.toFile(), password);
        var alias = "androiddebugkey";
        var publicKey = store.getCertificate(alias).getPublicKey();
        if (!knownKey().equals(Base64.getEncoder().encodeToString(publicKey.getEncoded()))) {
            throw new IllegalStateException("The apps know another key, so they would refuse this release");
        }

        var list = new StringBuilder();
        try (var files = Files.list(folder)) {
            for (var file : files.filter(f -> f.toString().endsWith(".apk") || f.toString().endsWith(".zip")).sorted().toList()) {
                var digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
                list.append(HexFormat.of().formatHex(digest)).append("  ").append(file.getFileName()).append('\n');
            }
        }
        if (list.isEmpty()) throw new IllegalStateException("No packages in " + folder);
        var content = list.toString().getBytes();
        var signer = Signature.getInstance("SHA256withRSA");
        signer.initSign((PrivateKey) store.getKey(alias, password));
        signer.update(content);
        Files.write(folder.resolve("SHA256SUMS.txt"), content);
        Files.writeString(folder.resolve("SHA256SUMS.txt.sig"), Base64.getEncoder().encodeToString(signer.sign()) + "\n");
        System.out.print("Signed\n" + list);
    }

    private static String knownKey() throws IOException {
        var source = Files.readString(Path.of("ui/src/jvmShared/kotlin/magcrop/ui/UpdateDownload.kt"));
        var parts = Pattern.compile("\"([A-Za-z0-9+/=]+)\"").matcher(source.substring(source.indexOf("RELEASE_KEY =")));
        var key = new StringBuilder();
        while (parts.find()) key.append(parts.group(1));
        return key.toString();
    }
}
