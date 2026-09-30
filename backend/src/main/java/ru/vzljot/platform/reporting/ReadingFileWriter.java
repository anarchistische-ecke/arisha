package ru.vzljot.platform.reporting;

import java.io.IOException;
import java.util.List;
import ru.vzljot.platform.readings.ReadingModels.Row;

interface ReadingFileWriter extends AutoCloseable {
    void write(List<Row> rows) throws IOException;
    void finish() throws IOException;
    @Override void close() throws IOException;
}
