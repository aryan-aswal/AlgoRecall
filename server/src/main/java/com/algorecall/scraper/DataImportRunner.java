package com.algorecall.scraper;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Imports the problem catalog once the application is ready. Runs asynchronously (off the
 * startup thread) so the server accepts requests immediately while the import continues.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DataImportRunner {

    private final LeetCodeImporter leetCodeImporter;
    private final GfgScraper gfgScraper;

    @Value("${app.import.enabled:true}")
    private boolean importEnabled;

    @Async
    @EventListener(ApplicationReadyEvent.class)
    public void runImport() {
        if (!importEnabled) {
            log.info("Data import is disabled. Set app.import.enabled=true to enable.");
            return;
        }

        log.info("=== Starting background data import ===");

        try {
            int leetcodeCount = leetCodeImporter.importProblems();
            log.info("LeetCode import completed: {} problems imported", leetcodeCount);
        } catch (Exception e) {
            log.error("LeetCode import failed: {}", e.getMessage(), e);
        }

        try {
            int gfgCount = gfgScraper.scrapeProblems();
            log.info("GFG scrape completed: {} problems imported", gfgCount);
        } catch (Exception e) {
            log.error("GFG scrape failed: {}", e.getMessage(), e);
        }

        log.info("=== Data import completed ===");
    }
}
