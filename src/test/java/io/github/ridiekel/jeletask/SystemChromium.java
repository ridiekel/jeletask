package io.github.ridiekel.jeletask;

import com.codeborne.selenide.Configuration;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Points Selenium at the Chromium and chromedriver of the operating system where Selenium Manager cannot fetch them.
 * <p>
 * Selenium Manager has no binary for Linux on ARM ("Linux ARM is not supported by Selenium Manager"), so on such a
 * machine nothing downloads a browser or a driver. With {@code webdriver.chrome.driver} set, Selenium skips Selenium
 * Manager altogether. Everywhere else this does nothing, and an explicit {@code -Dwebdriver.chrome.driver} or
 * {@code -Dselenide.browserBinary} always wins.
 */
final class SystemChromium {
    private static final String DRIVER_PROPERTY = "webdriver.chrome.driver";
    private static final Path DRIVER = Path.of("/usr/bin/chromedriver");
    private static final Path BROWSER = Path.of("/usr/bin/chromium");

    private SystemChromium() {
    }

    static void useWhereSeleniumManagerCannot() {
        if (!isLinuxOnArm()) {
            return;
        }
        if (System.getProperty(DRIVER_PROPERTY) == null && Files.isExecutable(DRIVER)) {
            System.setProperty(DRIVER_PROPERTY, DRIVER.toString());
        }
        if ((Configuration.browserBinary == null || Configuration.browserBinary.isEmpty()) && Files.isExecutable(BROWSER)) {
            Configuration.browserBinary = BROWSER.toString();
        }
    }

    private static boolean isLinuxOnArm() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String arch = System.getProperty("os.arch", "").toLowerCase();
        return os.contains("linux") && (arch.contains("aarch64") || arch.contains("arm"));
    }
}
