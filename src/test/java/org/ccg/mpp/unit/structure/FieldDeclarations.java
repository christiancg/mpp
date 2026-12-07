package org.ccg.mpp.unit.structure;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class FieldDeclarations {
    private static final Pattern TYPE_HEADER = Pattern.compile("\\b(class|interface|enum|record)\\s+[A-Z]\\w*");
    private static final Pattern ANNOTATION = Pattern.compile("@[\\w.]+(\\s*\\([^)]*\\))?");
    private static final Pattern MODIFIER = Pattern.compile("\\b(private|static)\\b");
    private static final Pattern NAME = Pattern.compile("(\\w+)\\s*(\\[\\s*])*\\s*$");

    private enum Block {
        CLASS_BODY, ENUM_BODY, INTERFACE_BODY, MEMBER_BODY, INITIALIZER
    }

    private record Frame(Block block, StringBuilder segment, boolean enumConstantsPending) {
    }

    private FieldDeclarations() {
    }

    static List<String> nonPrivateInstanceFields(String code) {
        final var found = new ArrayList<String>();
        final var frames = new ArrayDeque<Frame>();
        var segment = new StringBuilder();
        for (final var c : code.toCharArray()) {
            final var top = frames.peek();
            if (c == '{') {
                final var block = blockOpenedBy(top, segment.toString());
                frames.push(new Frame(block, segment, block == Block.ENUM_BODY));
                segment = new StringBuilder();
            } else if (c == '}') {
                final var closed = frames.pop();
                segment = closed.segment();
                if (closed.block() != Block.INITIALIZER) {
                    segment.setLength(0);
                } else {
                    segment.append("{}");
                }
            } else if (c == ';' && top != null && top.block() == Block.CLASS_BODY) {
                found.addAll(fieldsIn(segment.toString()));
                segment.setLength(0);
            } else if (c == ';' && top != null && top.block() == Block.ENUM_BODY && top.enumConstantsPending()) {
                frames.pop();
                frames.push(new Frame(Block.CLASS_BODY, top.segment(), false));
                segment.setLength(0);
            } else if (c == ';') {
                segment.setLength(0);
            } else {
                segment.append(c);
            }
        }
        return found;
    }

    private static Block blockOpenedBy(Frame enclosing, String rawHeader) {
        final var header = ANNOTATION.matcher(rawHeader).replaceAll(" ");
        final var inTypeBody = enclosing == null || enclosing.block() == Block.CLASS_BODY
                || enclosing.block() == Block.ENUM_BODY || enclosing.block() == Block.INTERFACE_BODY;
        final var matcher = TYPE_HEADER.matcher(header);
        if (inTypeBody && !header.contains("=") && matcher.find()) {
            return switch (matcher.group(1)) {
                case "enum" -> Block.ENUM_BODY;
                case "interface" -> Block.INTERFACE_BODY;
                default -> Block.CLASS_BODY;
            };
        }
        if (enclosing != null && enclosing.block() == Block.CLASS_BODY && header.contains("=")) {
            return Block.INITIALIZER;
        }
        return enclosing != null && enclosing.block() == Block.INITIALIZER ? Block.INITIALIZER : Block.MEMBER_BODY;
    }

    private static List<String> fieldsIn(String declaration) {
        final var text = ANNOTATION.matcher(declaration).replaceAll(" ").strip();
        final var equals = text.indexOf('=');
        final var head = equals < 0 ? text : text.substring(0, equals);
        if (head.isBlank() || head.contains("(") || MODIFIER.matcher(head).find() || head.startsWith("import ")
                || head.startsWith("package ")) {
            return List.of();
        }
        final var names = new ArrayList<String>();
        for (final var declarator : declarators(text)) {
            final var matcher = NAME.matcher(declarator);
            if (matcher.find()) {
                names.add(matcher.group(1));
            }
        }
        return names;
    }

    private static List<String> declarators(String text) {
        final var parts = new ArrayList<String>();
        var depth = 0;
        var inInitializer = false;
        var current = new StringBuilder();
        for (final var c : text.toCharArray()) {
            if (c == '<' || c == '(' || c == '[') {
                depth++;
            } else if (c == '>' || c == ')' || c == ']') {
                depth--;
            }
            if (c == '=' && depth == 0) {
                inInitializer = true;
            } else if (c == ',' && depth == 0) {
                parts.add(current.toString());
                current = new StringBuilder();
                inInitializer = false;
            } else if (!inInitializer) {
                current.append(c);
            }
        }
        parts.add(current.toString());
        return parts;
    }
}
