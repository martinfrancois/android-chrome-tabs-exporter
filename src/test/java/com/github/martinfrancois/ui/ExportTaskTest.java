package com.github.martinfrancois.ui;

import com.github.martinfrancois.ExportConsole;
import com.github.martinfrancois.testsupport.JavaFxToolkit;
import com.github.martinfrancois.ui.model.ConsoleLine;
import com.github.martinfrancois.ui.model.PresentationModel;
import javafx.application.Platform;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class ExportTaskTest {
    private PresentationModel model;
    private boolean errorOnFxThread;

    @BeforeAll
    static void bootToolkit() {
        JavaFxToolkit.startOnce();
    }

    @BeforeEach
    void startExport() {
        JavaFxToolkit.runAndWait(() -> {
            model = new PresentationModel() {
                @Override
                public void appendConsoleError(String message) {
                    errorOnFxThread = Platform.isFxApplicationThread();
                    super.appendConsoleError(message);
                }
            };
            model.startProgress();
        });
    }

    @Test
    void reportsDirectoryFailureWithoutFailingTheExport() throws Exception {
        ExportTask task = new ExportTask(model) {
            @Override
            boolean exportTabs(ExportConsole console) {
                return true;
            }

            @Override
            void openDirectory(File directory) throws IOException {
                throw new IOException("No file manager");
            }
        };

        task.run();

        assertThat(task.get()).isTrue();
        assertFinishedWithError("Couldn't open the export directory", "No file manager");
    }

    @Test
    void reportsAnUnexpectedTaskFailureEvenWithoutAnExceptionMessage() {
        ExportTask task = new ExportTask(model) {
            @Override
            boolean exportTabs(ExportConsole console) {
                throw new AssertionError();
            }
        };

        task.run();

        assertFinishedWithError("Export failed", "AssertionError");
    }

    @Test
    void doesNotRepeatAnErrorAlreadyReportedByTheExporter() {
        ExportTask task = new ExportTask(model) {
            @Override
            boolean exportTabs(ExportConsole console) {
                console.error("No device");
                return false;
            }
        };

        task.run();

        assertFinishedWithError("No device");
    }

    private void assertFinishedWithError(String... parts) {
        JavaFxToolkit.runAndWait(() -> {
            assertThat(model.getConsoleLines()).filteredOn(ConsoleLine::error).singleElement()
                    .satisfies(line -> assertThat(line.text()).contains(parts));
            assertThat(errorOnFxThread).isTrue();
            assertThat(model.executableProperty().get()).isTrue();
        });
    }
}
