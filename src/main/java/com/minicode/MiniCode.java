package com.minicode;

import com.minicode.config.AppConfig;
import com.minicode.config.ConfigException;
import com.minicode.config.ConfigLoader;
import com.minicode.tui.MiniCodeModel;
import com.minicode.tui.tea.Program;

import java.io.IOException;
import java.nio.file.Path;

public final class MiniCode {
    private static final Path CONFIG_PATH = Path.of(".minicode", "config.yaml");

    private MiniCode() {}

    public static void main(String[] args) {
        int exitCode = run();
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    static int run() {
        try {
            AppConfig config = ConfigLoader.load(CONFIG_PATH);
            MiniCodeModel model = new MiniCodeModel(config.providers());
            new Program(model).run();
            return 0;
        } catch (ConfigException exception) {
            System.err.println("MiniCode: " + exception.getMessage());
            return 1;
        } catch (IOException exception) {
            System.err.println("MiniCode: 无法初始化终端: " + safeMessage(exception));
            return 1;
        }
    }

    private static String safeMessage(IOException exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message.lines().findFirst().orElse("I/O 错误");
    }
}
