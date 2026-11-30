package org.ccg.mpp.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.ccg.mpp.ex.InvalidFilePathException;
import org.ccg.mpp.utils.FilePathGrammar;

public final class ProjectFilePath implements Comparable<ProjectFilePath> {
    private static final String SEPARATOR = FilePathGrammar.SEPARATOR;
    private static final ProjectFilePath ROOT = new ProjectFilePath(List.of());

    private final List<String> segments;
    private final String text;

    private ProjectFilePath(List<String> segments) {
        this.segments = List.copyOf(segments);
        this.text = FilePathGrammar.textOf(segments);
    }

    public static ProjectFilePath root() {
        return ROOT;
    }

    public static ProjectFilePath parse(String raw) throws InvalidFilePathException {
        try {
            return new ProjectFilePath(FilePathGrammar.segmentsOf(raw));
        } catch (IllegalArgumentException refused) {
            throw new InvalidFilePathException(refused.getMessage());
        }
    }

    public static ProjectFilePath ofStored(String normalized) {
        if (normalized.equals(SEPARATOR)) {
            return ROOT;
        }
        return new ProjectFilePath(List.of(normalized.substring(1).split(SEPARATOR)));
    }

    public List<String> segments() {
        return segments;
    }

    public boolean isRoot() {
        return segments.isEmpty();
    }

    public ProjectFilePath parent() {
        return isRoot() ? this : new ProjectFilePath(segments.subList(0, segments.size() - 1));
    }

    public String name() {
        return isRoot() ? "" : segments.getLast();
    }

    public String foldedName() {
        return name().toLowerCase(Locale.ROOT);
    }

    public ProjectFilePath child(String name) {
        final var childSegments = new ArrayList<>(segments);
        childSegments.add(name);
        return new ProjectFilePath(childSegments);
    }

    public boolean isWithin(ProjectFilePath ancestor) {
        return segments.size() >= ancestor.segments.size()
                && segments.subList(0, ancestor.segments.size()).equals(ancestor.segments);
    }

    public ProjectFilePath rebased(ProjectFilePath from, ProjectFilePath to) {
        final var rebasedSegments = new ArrayList<>(to.segments);
        rebasedSegments.addAll(segments.subList(from.segments.size(), segments.size()));
        return new ProjectFilePath(rebasedSegments);
    }

    public List<ProjectFilePath> ancestors() {
        final var ancestors = new ArrayList<ProjectFilePath>(segments.size());
        for (var depth = 1; depth < segments.size(); depth++) {
            ancestors.add(new ProjectFilePath(segments.subList(0, depth)));
        }
        return ancestors;
    }

    public String subtreeLowerBound() {
        return isRoot() ? SEPARATOR : text + SEPARATOR;
    }

    @Override
    public int compareTo(ProjectFilePath other) {
        return text.compareTo(other.text);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ProjectFilePath path && text.equals(path.text);
    }

    @Override
    public int hashCode() {
        return text.hashCode();
    }

    @Override
    public String toString() {
        return text;
    }
}
