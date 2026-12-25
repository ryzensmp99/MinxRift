package com.minxforge.rift.core;

import com.minxforge.rift.MinxRift;
import org.bukkit.Bukkit;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.logging.Level;

public final class AsyncExecutor {

    private final MinxRift plugin;
    private final ExecutorService executorService;

    public AsyncExecutor(MinxRift plugin) {
        this.plugin = plugin;
        AtomicInteger threadIndex = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "MinxRift-Async-" + threadIndex.getAndIncrement());
            thread.setDaemon(true);
            thread.setUncaughtExceptionHandler((t, ex) ->
                    plugin.getLogger().log(Level.SEVERE, "Uncaught exception on thread " + t.getName(), ex));
            return thread;
        };
        this.executorService = Executors.newFixedThreadPool(2, factory);
    }

    public void execute(Runnable task) {
        if (executorService.isShutdown()) {
            return;
        }
        executorService.execute(() -> {
            try {
                task.run();
            } catch (Exception ex) {
                plugin.getLogger().log(Level.SEVERE, "Async task failed", ex);
            }
        });
    }

    public <T> CompletableFuture<T> supply(Supplier<T> supplier) {
        return CompletableFuture.supplyAsync(supplier, executorService);
    }

    public CompletableFuture<Void> runAsync(Runnable runnable) {
        return CompletableFuture.runAsync(runnable, executorService);
    }

    public void runSync(Runnable task) {
        if (!plugin.isEnabled()) {
            return;
        }
        if (Bukkit.isPrimaryThread()) {
            task.run();
            return;
        }
        Bukkit.getScheduler().runTask(plugin, task);
    }

    public void shutdown() {
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
            }
        } catch (InterruptedException ex) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
