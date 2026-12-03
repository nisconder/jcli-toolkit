package com.jcli.fileops;

import com.jcli.core.CliCommand;
import com.jcli.core.Logger;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.Scanner;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;

@Command(name = "sync", description = "Sync directories", mixinStandardHelpOptions = true)
public class FileSyncCommand implements CliCommand, Callable<Integer> {
    @Option(names = {"-s", "--source"}, description = "Source directory", required = true)
    private String sourceDir;

    @Option(names = {"-t", "--target"}, description = "Target directory", required = true)
    private String targetDir;

    @Option(names = {"-x", "--exclude"}, description = "Skip matching files and directories during copy and deletion (path regex)")
    private Pattern exclude;

    @Option(names = {"-d", "--delete"}, description = "Delete extra files in target")
    private boolean deleteExtra;

    @Option(names = {"-y", "--dry-run"}, description = "Preview changes without executing")
    private boolean dryRun;

    @Option(names = {"-c", "--confirm"}, description = "Confirm before syncing")
    private boolean confirm;

    @Option(names = {"-v", "--verbose"}, description = "Verbose output")
    private boolean verbose;

    @Override
    public String name() {
        return "sync";
    }

    @Override
    public String description() {
        return "Sync directories";
    }

    @Override
    public int execute(String[] args) throws Exception {
        return new picocli.CommandLine(this).execute(args);
    }

    @Override
    public Integer call() {
        if (verbose) {
            Logger.setVerbose(true);
        }

        Path source = Paths.get(sourceDir);
        Path target = Paths.get(targetDir);

        if (!Files.exists(source)) {
            Logger.error("Source directory does not exist: " + sourceDir);
            return 1;
        }

        List<SyncOperation> operations;
        try {
            operations = calculateOperations(source, target);
        } catch (IOException e) {
            Logger.error("Failed to calculate operations: " + e.getMessage());
            return 1;
        }

        if (operations.isEmpty()) {
            Logger.info("No changes needed");
            return 0;
        }

        Logger.info("Operations to perform:");
        for (SyncOperation op : operations) {
            System.out.println("  " + op.type() + ": " + op.source() + " -> " + op.target());
        }

        if (dryRun) {
            Logger.info("Dry run mode - no changes made");
            return 0;
        }

        if (confirm) {
            System.out.print("Proceed with sync? (y/n): ");
            String response;
            if (System.console() != null) {
                response = System.console().readLine();
            } else {
                try (Scanner scanner = new Scanner(System.in)) {
                    response = scanner.nextLine();
                }
            }
            if (!response.equalsIgnoreCase("y")) {
                Logger.info("Cancelled");
                return 0;
            }
        }

        int successCount = 0;
        int failCount = 0;
        for (SyncOperation op : operations) {
            try {
                switch (op.type()) {
                    case COPY:
                        if (Files.isDirectory(op.source())) {
                            Files.createDirectories(op.target());
                        } else {
                            Path parent = op.target().getParent();
                            if (parent != null) {
                                Files.createDirectories(parent);
                            }
                            Files.copy(op.source(), op.target(), StandardCopyOption.REPLACE_EXISTING);
                        }
                        break;
                    case DELETE:
                        Files.delete(op.target());
                        break;
                }
                if (verbose) {
                    Logger.info("Completed: " + op.type() + " " + op.target());
                }
                successCount++;
            } catch (IOException e) {
                Logger.error("Failed: " + op.type() + " " + op.target() + " - " + e.getMessage());
                failCount++;
            }
        }

        Logger.info("Completed " + successCount + " operations");
        if (failCount > 0) {
            Logger.warn("Failed " + failCount + " operations");
            return 1;
        }

        return 0;
    }

    private boolean isExcluded(Path source, Path relative) {
        return exclude != null && (exclude.matcher(relative.toString()).matches()
                || exclude.matcher(source.resolve(relative).toString()).matches());
    }

    private List<SyncOperation> calculateOperations(Path source, Path target) throws IOException {
        List<SyncOperation> operations = new ArrayList<>();
        Set<Path> pathsToKeep = new HashSet<>();

        if (!dryRun && !Files.exists(target)) {
            Files.createDirectories(target);
        }

        Files.walkFileTree(source, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes attrs) {
                Path relative = source.relativize(d);
                if (!d.equals(source) && isExcluded(source, relative)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Path targetDir = target.resolve(relative);
                pathsToKeep.add(targetDir);
                if (!dryRun) {
                    try {
                        if (!Files.exists(targetDir)) {
                            Files.createDirectories(targetDir);
                        }
                    } catch (IOException e) {
                        Logger.warn("Failed to create directory: " + targetDir);
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                Path relative = source.relativize(file);
                if (isExcluded(source, relative)) {
                    return FileVisitResult.CONTINUE;
                }

                Path targetFile = target.resolve(relative);
                pathsToKeep.add(targetFile);

                boolean needsCopy = false;
                if (!Files.exists(targetFile)) {
                    needsCopy = true;
                } else {
                    try {
                        BasicFileAttributes targetAttrs = Files.readAttributes(targetFile, BasicFileAttributes.class);
                        if (attrs.lastModifiedTime().compareTo(targetAttrs.lastModifiedTime()) > 0) {
                            needsCopy = true;
                        }
                    } catch (IOException e) {
                        needsCopy = true;
                    }
                }

                if (needsCopy) {
                    operations.add(new SyncOperation(file, targetFile, OperationType.COPY));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
                if (deleteExtra) {
                    throw exc;
                }
                Logger.warn("Failed to visit: " + file + " - " + exc.getMessage());
                return FileVisitResult.CONTINUE;
            }
        });

        if (deleteExtra && !Files.notExists(target)) {
            Files.walkFileTree(target, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(target) && isExcluded(source, target.relativize(dir))) {
                        pathsToKeep.add(dir.getParent());
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (isExcluded(source, target.relativize(file))) {
                        pathsToKeep.add(file);
                    }
                    return planDeletion(file);
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    if (exc != null) {
                        throw exc;
                    }
                    return planDeletion(dir);
                }

                private FileVisitResult planDeletion(Path path) {
                    if (path.equals(target)) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (pathsToKeep.contains(path)) {
                        // A retained child keeps each ancestor as the walk unwinds.
                        pathsToKeep.add(path.getParent());
                    } else {
                        operations.add(new SyncOperation(null, path, OperationType.DELETE));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }

        return operations;
    }

    record SyncOperation(Path source, Path target, OperationType type) {
    }

    enum OperationType {COPY, DELETE}
}
