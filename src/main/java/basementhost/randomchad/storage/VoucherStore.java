package basementhost.randomchad.storage;

import basementhost.randomchad.model.TitleVoucher;
import basementhost.randomchad.util.AtomicFileWriter;
import basementhost.randomchad.util.ConfigValues;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class VoucherStore implements RecordStore<TitleVoucher> {
    private final Path directory;

    public VoucherStore(Path directory) {
        this.directory = directory;
    }

    @Override
    public TitleVoucher load(UUID id) throws IOException {
        Path file = file(id);
        if (Files.notExists(file)) {
            return null;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (InvalidConfigurationException exception) {
            throw new IOException("Cannot read voucher " + id, exception);
        }
        return decode(id, yaml, file.toString());
    }

    static TitleVoucher read(UUID id, String payload, String source) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(payload);
        } catch (InvalidConfigurationException exception) {
            throw new IOException("Cannot read voucher " + source + ": " + exception.getMessage(), exception);
        }
        return decode(id, yaml, source);
    }

    private static TitleVoucher decode(UUID id, YamlConfiguration yaml, String source) throws IOException {
        try {
            ConfigValues.integer(yaml, "schema-version", -1, 1, 1);
            Object duration = yaml.get("duration-millis");
            if (!(duration instanceof Long || duration instanceof Integer)) {
                throw new IllegalArgumentException("duration-millis must be an integer.");
            }
            String reservedBy = ConfigValues.text(yaml, "reserved-by", "");
            return new TitleVoucher(id, ConfigValues.text(yaml, "tag-id", null), ((Number) duration).longValue(),
                    reservedBy.isEmpty() ? null : UUID.fromString(reservedBy), ConfigValues.bool(yaml, "redeemed", false));
        } catch (IllegalArgumentException exception) {
            throw new IOException("Cannot read voucher " + source + ": " + exception.getMessage(), exception);
        }
    }

    @Override
    public void save(TitleVoucher voucher) throws IOException {
        AtomicFileWriter.write(file(voucher.id()), encode(voucher));
    }

    static String encode(TitleVoucher voucher) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("schema-version", 1);
        yaml.set("tag-id", voucher.tagId());
        yaml.set("duration-millis", voucher.durationMillis());
        yaml.set("redeemed", voucher.redeemed());
        if (voucher.reservedBy() != null) {
            yaml.set("reserved-by", voucher.reservedBy().toString());
        }
        return yaml.saveToString();
    }

    private Path file(UUID id) {
        return directory.resolve(id + ".yml");
    }
}
