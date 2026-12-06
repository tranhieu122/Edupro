package com.hieu.edurepo.assistant.voice;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.nio.file.Files;
import java.nio.file.Path;

/** One native model per application; each recording receives its own recognizer. */
@Component
public class VoskModelManager {
    private final VoiceProperties properties;
    private Model model;
    private String status = "NOT_LOADED";
    private long loadMillis;

    public VoskModelManager(VoiceProperties properties) { this.properties = properties; }

    public Path modelPath() {
        Path direct = Path.of(properties.getModelPath()).toAbsolutePath().normalize();
        if (hasModelFiles(direct)) return direct;
        Path configured = Path.of(properties.getModelPath());
        if (!configured.isAbsolute()) {
            Path nested = Path.of("EduRepo").resolve(configured).toAbsolutePath().normalize();
            if (hasModelFiles(nested)) return nested;
        }
        return direct;
    }

    public boolean modelFilesPresent() {
        return hasModelFiles(modelPath());
    }

    private static boolean hasModelFiles(Path root) {
        boolean graphPresent = Files.isRegularFile(root.resolve("graph/HCLG.fst"))
                || Files.isRegularFile(root.resolve("graph/HCLr.fst"))
                && Files.isRegularFile(root.resolve("graph/Gr.fst"));
        return Files.isRegularFile(root.resolve("am/final.mdl"))
                && graphPresent && Files.isRegularFile(root.resolve("conf/model.conf"));
    }

    public synchronized boolean available() {
        if (!properties.isEnabled()) {
            status = "DISABLED";
            return false;
        }
        if (model != null) return true;
        if (!modelFilesPresent()) {
            status = "MODEL_MISSING";
            return false;
        }
        long start = System.nanoTime();
        try {
            model = new Model(modelPath().toString());
            loadMillis = (System.nanoTime() - start) / 1_000_000;
            status = "READY";
            return true;
        } catch (LinkageError error) {
            status = "NATIVE_UNAVAILABLE";
        } catch (Exception error) {
            status = "MODEL_LOAD_FAILED";
        }
        return false;
    }

    public synchronized Recognizer newRecognizer() throws java.io.IOException {
        if (!available()) throw new IllegalStateException(status);
        return new Recognizer(model, properties.getSampleRate());
    }

    public synchronized String status() {
        if (!properties.isEnabled()) return "DISABLED";
        if (model != null) return "READY";
        if (!modelFilesPresent()) return "MODEL_MISSING";
        return status;
    }

    public synchronized long loadMillis() { return loadMillis; }

    @PreDestroy
    public synchronized void close() {
        if (model != null) model.close();
        model = null;
        status = "NOT_LOADED";
    }
}
