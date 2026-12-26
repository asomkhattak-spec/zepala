package com.zepala.app.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import com.zepala.app.core.TransferModels.LogRecord;

/**
 * Pure offline flat-file history store (tab-escaped lines) so verified transfer
 * receipts survive app restarts with zero cloud sync or database dependency.
 */
public final class LocalHistoryStore {

    private final File file;

    public LocalHistoryStore(File storageDir) {
        this.file = new File(storageDir, "zepala_history.tsv");
    }

    public synchronized List<LogRecord> loadAll() {
        List<LogRecord> list = new ArrayList<>();
        if (!file.exists()) {
            return list;
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] data = new byte[(int) Math.min(file.length(), 512 * 1024)];
            int read = fis.read(data);
            if (read <= 0) {
                return list;
            }
            String text = new String(data, 0, read, StandardCharsets.UTF_8);
            String[] lines = text.split("\n");
            for (String line : lines) {
                String[] parts = line.split("\t");
                if (parts.length >= 9) {
                    list.add(new LogRecord(
                            Long.parseLong(parts[0]),
                            unescape(parts[1]),
                            unescape(parts[2]),
                            unescape(parts[3]),
                            Double.parseDouble(parts[4]),
                            Long.parseLong(parts[5]),
                            Double.parseDouble(parts[6]),
                            Integer.parseInt(parts[7]),
                            unescape(parts[8])
                    ));
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public synchronized void prepend(LogRecord record) {
        List<LogRecord> all = loadAll();
        all.add(0, record);
        while (all.size() > 50) {
            all.remove(all.size() - 1);
        }
        StringBuilder sb = new StringBuilder();
        for (LogRecord r : all) {
            sb.append(r.timestampMs).append('\t')
                    .append(escape(r.peerName)).append('\t')
                    .append(escape(r.summary)).append('\t')
                    .append(escape(r.transportLabel)).append('\t')
                    .append(r.avgBytesPerSec).append('\t')
                    .append(r.totalBytes).append('\t')
                    .append(r.elapsedSeconds).append('\t')
                    .append(r.purityScore).append('\t')
                    .append(escape(r.sha256Short)).append('\n');
        }
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(file, false)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static String unescape(String s) {
        return s == null ? "" : s;
    }
}
