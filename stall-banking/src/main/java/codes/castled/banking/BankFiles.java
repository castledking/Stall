package codes.castled.banking;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.StandardOpenOption.*;

/** Independent snapshots. A transaction is replaced only after its next version is durable. */
final class BankFiles {
    private static final Gson JSON = new Gson();
    private final Path dir;
    BankFiles(Path dir) throws IOException { this.dir = Files.createDirectories(dir); }

    <T> T read(String file, Class<T> type) throws IOException {
        return Objects.requireNonNull(JSON.fromJson(Files.readString(dir.resolve(file)),type),file);
    }
    List<String> orders() throws IOException {
        try (var files = Files.list(dir)) {
            return files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".order")).toList();
        }
    }
    void put(String file, Object value) throws IOException {
        Path tmp = Files.createTempFile(dir,".save-",".tmp");
        try {
            Files.writeString(tmp, JSON.toJson(value), WRITE, TRUNCATE_EXISTING);
            try (var out = FileChannel.open(tmp,WRITE)) { out.force(true); }
            Files.move(tmp, dir.resolve(file), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            if (java.io.File.separatorChar == '/') try (var parent = FileChannel.open(dir,READ)) { parent.force(true); }
        } finally { Files.deleteIfExists(tmp); }
    }
}
