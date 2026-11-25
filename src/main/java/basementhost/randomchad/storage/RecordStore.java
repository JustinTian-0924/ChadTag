package basementhost.randomchad.storage;

import java.io.IOException;
import java.util.UUID;

public interface RecordStore<T> {
    T load(UUID id) throws IOException;

    void save(T record) throws IOException;
}
