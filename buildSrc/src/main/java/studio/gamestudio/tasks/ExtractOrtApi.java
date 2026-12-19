package studio.gamestudio.tasks;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

/** Keep the Java API available while leaving the native runtime in the optional engine pack. */
public abstract class ExtractOrtApi extends DefaultTask {
    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getArchive();

    @Input
    public abstract Property<String> getExpectedSha256();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @TaskAction
    public void extract() throws IOException, NoSuchAlgorithmException {
        Path input = getArchive().getSingleFile().toPath();
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (var stream = new DigestInputStream(Files.newInputStream(input), sha)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        if (!HexFormat.of().formatHex(sha.digest()).equals(getExpectedSha256().get())) {
            throw new GradleException("ONNX Runtime SHA-256 mismatch. Check the source, then retry "
                    + "with --refresh-dependencies. Do not change the pinned digest to bypass verification.");
        }
        Path output = getOutputJar().get().getAsFile().toPath();
        try (ZipFile aar = new ZipFile(input.toFile())) {
            ZipEntry api = aar.getEntry("classes.jar");
            if (api == null) throw new GradleException("ONNX Runtime AAR has no classes.jar");
            Files.createDirectories(output.getParent());
            try (InputStream data = aar.getInputStream(api)) {
                Files.copy(data, output, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
}
