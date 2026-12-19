import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.Base64;
import java.util.HexFormat;

/** Run through prepare_update.py. The exact payload bytes are covered by the installed APK signer. */
class SignManifest {
    public static void main(String[] args) throws Exception {
        var store = KeyStore.getInstance(new File(args[0]), System.getenv("GS_STORE_PASS").toCharArray());
        var certificate = store.getCertificate(args[1]);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        if (!digest.equalsIgnoreCase(args[2])) throw new IllegalArgumentException("Signer mismatch");
        PrivateKey key = (PrivateKey) store.getKey(args[1], System.getenv("GS_KEY_PASS").toCharArray());
        String algorithm = switch (key.getAlgorithm()) {
            case "RSA" -> "SHA256withRSA";
            case "EC" -> "SHA256withECDSA";
            default -> throw new IllegalArgumentException("Unsupported key type");
        };
        byte[] payload = Files.readAllBytes(Path.of(args[3]));
        Signature signature = Signature.getInstance(algorithm);
        signature.initSign(key);
        signature.update(payload);
        byte[] signed = signature.sign();
        signature.initVerify(certificate.getPublicKey());
        signature.update(payload);
        if (!signature.verify(signed)) throw new IllegalStateException("Invalid signature");
        System.out.print(Base64.getEncoder().encodeToString(signed));
    }
}
