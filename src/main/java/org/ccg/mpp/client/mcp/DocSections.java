package org.ccg.mpp.client.mcp;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public final class DocSections {
    public static final String SCHEME = "mpp://";
    public static final String MIME_TYPE = "text/markdown";
    public static final List<String> DOCUMENTS = List.of("protocol", "simplejs", "files");
    private static final String FOLDER = "/mcp/docs/";
    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*$");
    private static final Pattern NOT_IN_SLUG = Pattern.compile("[^\\p{L}\\p{N}\\p{M}_\\- ]");
    private static final int FIRST_SECTION_LEVEL = 2;
    private static final int LAST_SECTION_LEVEL = 3;

    public record Section(String uri, String name, String text) {
    }

    private record Heading(int line, int level, String text, String slug) {
    }

    private final Map<String, Section> byUri;

    private DocSections(Map<String, Section> byUri) {
        this.byUri = byUri;
    }

    public static DocSections load() {
        final var documents = new LinkedHashMap<String, String>();
        for (final var document : DOCUMENTS) {
            documents.put(document, BundledResources.read(FOLDER + document + ".md"));
        }
        return of(documents);
    }

    public static DocSections of(Map<String, String> documents) {
        final var byUri = new LinkedHashMap<String, Section>();
        documents.forEach((document, text) -> {
            for (final var section : sectionsOf(document, text)) {
                byUri.put(section.uri(), section);
            }
        });
        return new DocSections(byUri);
    }

    public List<Section> sections() {
        return List.copyOf(byUri.values());
    }

    public Optional<Section> read(String uri) {
        return Optional.ofNullable(byUri.get(uri));
    }

    public static String slug(String heading) {
        return NOT_IN_SLUG.matcher(heading.strip().toLowerCase(Locale.ROOT)).replaceAll("").replace(' ', '-');
    }

    private static List<Section> sectionsOf(String document, String text) {
        final var lines = text.split("\n", -1);
        final var headings = headingsOf(lines);
        final var sections = new ArrayList<Section>();
        for (var i = 0; i < headings.size(); i++) {
            final var heading = headings.get(i);
            if (heading.level() < FIRST_SECTION_LEVEL || heading.level() > LAST_SECTION_LEVEL) {
                continue;
            }
            final var end = endOf(headings, i, lines.length);
            sections.add(new Section(SCHEME + document + "/" + heading.slug(), heading.text(),
                    String.join("\n", List.of(lines).subList(heading.line(), end)).strip()));
        }
        return sections;
    }

    private static int endOf(List<Heading> headings, int index, int lineCount) {
        final var level = headings.get(index).level();
        for (var next = index + 1; next < headings.size(); next++) {
            if (headings.get(next).level() <= level) {
                return headings.get(next).line();
            }
        }
        return lineCount;
    }

    private static List<Heading> headingsOf(String[] lines) {
        final var headings = new ArrayList<Heading>();
        final var seen = new HashMap<String, Integer>();
        var inFence = false;
        for (var i = 0; i < lines.length; i++) {
            final var stripped = lines[i].strip();
            if (stripped.startsWith("```") || stripped.startsWith("~~~")) {
                inFence = !inFence;
                continue;
            }
            final var matcher = HEADING.matcher(lines[i]);
            if (inFence || !matcher.matches()) {
                continue;
            }
            final var base = slug(matcher.group(2));
            final int earlier = seen.merge(base, 1, Integer::sum) - 1;
            headings.add(new Heading(i, matcher.group(1).length(), matcher.group(2),
                    earlier == 0 ? base : base + "-" + earlier));
        }
        return headings;
    }
}
