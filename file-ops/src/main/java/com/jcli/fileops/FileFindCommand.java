package com.jcli.fileops;

import com.jcli.core.CliCommand;
import com.jcli.core.Logger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;

@Command(name = "find", description = "Find files in directory", mixinStandardHelpOptions = true)
public class FileFindCommand implements CliCommand, Callable<Integer> {
    @Option(names = {"-d", "--dir"}, description = "Directory to search", defaultValue = ".")
    private String dir;

    @Option(names = {"-e", "--ext"}, description = "File extension")
    private String ext;

    @Option(names = {"-n", "--name"}, description = "File name pattern (* and ? wildcards)")
    private String namePattern;

    @Option(names = {"-s", "--size-gt"}, description = "Size greater than (bytes)")
    private String sizeGtStr;

    @Option(names = {"-z", "--size-lt"}, description = "Size less than (bytes)")
    private String sizeLtStr;

    @Option(names = {"-t", "--newer"}, description = "Modified after (timestamp or days:7d)")
    private String newerStr;

    @Option(names = {"-o", "--output"}, description = "Output format: list, json, csv", defaultValue = "list")
    private String output;

    @Option(names = {"-p", "--depth"}, description = "Maximum recursion depth")
    private String depthStr;

    @Option(names = {"-v", "--verbose"}, description = "Show verbose output")
    private boolean verbose;

    @Override
    public String name() {
        return "find";
    }

    @Override
    public String description() {
        return "Find files in directory";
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

        Path startDir = Paths.get(dir);
        if (!Files.exists(startDir)) {
            Logger.error("Directory does not exist: " + dir);
            return 1;
        }

        int maxDepth = depthStr != null ? Math.max(0, Integer.parseInt(depthStr)) : Integer.MAX_VALUE;
        String suffix = ext == null ? null : "." + ext.toLowerCase(Locale.ROOT);
        Pattern nameFilter = namePattern == null ? null : compileNamePattern(namePattern);
        long minSize = sizeGtStr == null ? -1L : parseSize(sizeGtStr);
        Long maxSize = sizeLtStr == null ? null : parseSize(sizeLtStr);
        long modifiedSince = newerStr == null ? Long.MIN_VALUE : parseNewer(newerStr);

        List<FileInfo> results = new ArrayList<>();
        FileVisitor<Path> visitor = new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException exc) {
                return exc == null ? FileVisitResult.CONTINUE : visitFileFailed(directory, exc);
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                // At maxDepth the JDK also sends directories to visitFile.
                if (attrs.isDirectory() || attrs.size() <= minSize || (maxSize != null && attrs.size() >= maxSize)
                        || attrs.lastModifiedTime().toMillis() < modifiedSince) {
                    return FileVisitResult.CONTINUE;
                }
                String name = file.getFileName().toString();
                if ((suffix == null || name.toLowerCase(Locale.ROOT).endsWith(suffix))
                        && (nameFilter == null || nameFilter.matcher(name).matches())) {
                    results.add(new FileInfo(file, attrs));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                Logger.warn("Failed to visit: " + file + " - " + exc.getMessage());
                return FileVisitResult.CONTINUE;
            }
        };

        try {
            Files.walkFileTree(startDir, Set.of(), maxDepth, visitor);
        } catch (IOException e) {
            Logger.error("Failed to walk directory: " + e.getMessage());
            return 1;
        }

        if ("json".equals(output)) {
            outputJson(results);
        } else if ("csv".equals(output)) {
            outputCsv(results);
        } else {
            outputList(results);
        }

        return 0;
    }

    private static Pattern compileNamePattern(String glob) {
        // Only * and ? are wildcards. Quote literal dots, brackets, plus signs, etc.
        String quoted = Pattern.quote(glob.replaceAll("\\*+", "*"));
        return Pattern.compile(quoted.replace("*", "\\E.*\\Q").replace("?", "\\E.\\Q"), Pattern.DOTALL);
    }

    private long parseSize(String sizeStr) {
        sizeStr = sizeStr.toLowerCase(Locale.ROOT);
        long multiplier = 1;
        if (sizeStr.endsWith("k")) {
            multiplier = 1024;
            sizeStr = sizeStr.substring(0, sizeStr.length() - 1);
        } else if (sizeStr.endsWith("m")) {
            multiplier = 1024 * 1024;
            sizeStr = sizeStr.substring(0, sizeStr.length() - 1);
        } else if (sizeStr.endsWith("g")) {
            multiplier = 1024 * 1024 * 1024;
            sizeStr = sizeStr.substring(0, sizeStr.length() - 1);
        }
        return Long.parseLong(sizeStr) * multiplier;
    }

    private long parseNewer(String newerStr) {
        newerStr = newerStr.toLowerCase(Locale.ROOT);
        if (newerStr.endsWith("d")) {
            int days = Integer.parseInt(newerStr.substring(0, newerStr.length() - 1));
            return System.currentTimeMillis() - (days * 24L * 60 * 60 * 1000);
        }
        try {
            return Long.parseLong(newerStr);
        } catch (NumberFormatException e) {
            return System.currentTimeMillis();
        }
    }

    private void outputList(List<FileInfo> results) {
        for (FileInfo info : results) {
            System.out.println(info.path());
        }
    }

    private void outputJson(List<FileInfo> results) {
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        Logger.json(gson.toJson(results));
    }

    private void outputCsv(List<FileInfo> results) {
        System.out.println("path,size,modified");
        for (FileInfo info : results) {
            System.out.println(info.path() + "," + info.size() + "," + info.lastModified());
        }
    }

    record FileInfo(String path, long size, long lastModified) {
        FileInfo(Path path, BasicFileAttributes attrs) {
            this(path.toAbsolutePath().toString(), attrs.size(), attrs.lastModifiedTime().toMillis());
        }
    }
}
