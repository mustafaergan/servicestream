package com.optona.servicestream;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The file exchanges are exported to and imported from, to hand captured requests to someone else. */
final class ExchangeFile {
    static final String FORMAT = "servicestream";

    String format = FORMAT;
    int version = 1;
    String exported;
    List<Exchange> exchanges = new ArrayList<>();

    private ExchangeFile() {}

    static void write(Path file, List<Exchange> exchanges) throws IOException {
        ExchangeFile content = new ExchangeFile();
        content.exported = Instant.now().toString();
        content.exchanges = exchanges;
        Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        Files.write(file, gson.toJson(content).getBytes(StandardCharsets.UTF_8));
    }

    /** The valid exchanges of a file written by {@link #write}. */
    static List<Exchange> read(Path file) throws IOException {
        ExchangeFile content;
        try {
            content = new Gson().fromJson(new String(Files.readAllBytes(file), StandardCharsets.UTF_8), ExchangeFile.class);
        } catch (RuntimeException e) {
            throw new IOException("Not a Service Stream export file", e);
        }
        if (content == null || !FORMAT.equals(content.format) || content.exchanges == null) {
            throw new IOException("Not a Service Stream export file");
        }
        List<Exchange> valid = new ArrayList<>();
        for (Exchange exchange : content.exchanges) {
            if (exchange == null) continue;
            if (exchange.id == null) exchange.id = "";
            if (exchange.isValid()) valid.add(exchange);
        }
        return valid;
    }
}
