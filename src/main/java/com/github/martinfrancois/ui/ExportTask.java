package com.github.martinfrancois.ui;

import com.github.martinfrancois.ExportConsole;
import com.github.martinfrancois.TabsExporter;
import com.github.martinfrancois.ui.model.PresentationModel;
import javafx.concurrent.Task;

import java.awt.Desktop;
import java.io.File;
import java.io.IOException;

/** Runs one export off the JavaFX thread and opens the export directory when it succeeds. */
class ExportTask extends Task<Boolean> {
    private final PresentationModel model;

    ExportTask(PresentationModel model) {
        this.model = model;
    }

    @Override
    protected Boolean call() {
        FxThreadConsole console = new FxThreadConsole(model);
        boolean success = exportTabs(console);
        if (success) {
            try {
                openDirectory(new File(model.getPath()));
            } catch (Exception e) {
                // The file was saved even if the file manager couldn't be opened.
                console.error("Couldn't open the export directory: " + e);
            }
        }
        return success;
    }

    @Override
    protected void succeeded() {
        super.succeeded();
        model.stopProgress();
    }

    @Override
    protected void failed() {
        super.failed();
        model.appendConsoleError("Export failed: " + getException());
        model.stopProgress();
    }

    boolean exportTabs(ExportConsole console) {
        return TabsExporter.export(model.getPath(), console);
    }

    void openDirectory(File directory) throws IOException {
        if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().open(directory);
        }
    }
}
