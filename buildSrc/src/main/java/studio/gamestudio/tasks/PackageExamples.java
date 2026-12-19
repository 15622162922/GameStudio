package studio.gamestudio.tasks;

import groovy.json.JsonSlurper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.FileSystemOperations;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import javax.inject.Inject;

/** The generated assets directory is also the source for the downloadable samples. */
public abstract class PackageExamples extends DefaultTask {
    private static final List<String> EXAMPLES = List.of(
            "community.launcher", "community.lightgrid", "community.media", "community.quick");

    @InputDirectory
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getSourceRoot();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDir();

    @Inject
    protected abstract FileSystemOperations getFiles();

    @TaskAction
    public void buildExamples() throws IOException {
        Path root = getSourceRoot().get().getAsFile().toPath();
        Path dest = getOutputDir().get().getAsFile().toPath().resolve("plugins");
        getFiles().delete(spec -> spec.delete(dest));
        Files.createDirectories(dest);
        for (String id : EXAMPLES) {
            Path source = root.resolve(id);
            var manifest = (Map<?, ?>) new JsonSlurper().parseText(
                    Files.readString(source.resolve("manifest.json")));
            if (!id.equals(manifest.get("pluginId"))
                    || !(manifest.get("version") instanceof String version) || version.isBlank()) {
                throw new GradleException("Incorrect pluginId or missing version in " + id);
            }
            try (var paths = Files.walk(source);
                 var zip = new ZipOutputStream(Files.newOutputStream(dest.resolve(id + ".hplugin")))) {
                for (Path path : paths.sorted().toList()) {
                    if (Files.isSymbolicLink(path)) throw new GradleException("Unexpected link: " + path);
                    if (Files.isDirectory(path)) continue;
                    String name = source.relativize(path).toString().replace('\\', '/');
                    if (!name.matches("manifest[.]json|main[.]js|ui/[a-zA-Z0-9_-]+[.](html|css|js)")) {
                        throw new GradleException("Unexpected file in " + id + ": " + name);
                    }
                    byte[] bytes = Files.readAllBytes(path);
                    CRC32 crc = new CRC32();
                    crc.update(bytes);
                    ZipEntry entry = new ZipEntry(name);
                    entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(bytes.length);
                    entry.setCrc(crc.getValue());
                    zip.putNextEntry(entry);
                    zip.write(bytes);
                    zip.closeEntry();
                }
            }
        }
    }
}
