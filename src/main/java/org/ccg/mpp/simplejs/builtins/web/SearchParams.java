package org.ccg.mpp.simplejs.builtins.web;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.ccg.mpp.simplejs.values.JsObject;

public final class SearchParams implements Owned {
    private final List<String[]> list = new ArrayList<>();
    private UrlState url;
    private JsObject object;

    @Override
    public void attach(JsObject self) {
        object = self;
    }

    JsObject getObject() {
        return object;
    }

    void linkTo(UrlState owner) {
        url = owner;
    }

    int size() {
        return list.size();
    }

    String[] pairAt(int index) {
        return list.get(index);
    }

    List<String[]> pairs() {
        return List.copyOf(list);
    }

    static SearchParams parse(String query) {
        final var params = new SearchParams();
        params.replace(query);
        return params;
    }

    void replace(String query) {
        list.clear();
        if (query == null) {
            return;
        }
        for (final var sequence : query.split("&", -1)) {
            if (sequence.isEmpty()) {
                continue;
            }
            final var equals = sequence.indexOf('=');
            final var name = equals < 0 ? sequence : sequence.substring(0, equals);
            final var value = equals < 0 ? "" : sequence.substring(equals + 1);
            list.add(new String[]{Percent.decodeForm(name), Percent.decodeForm(value)});
        }
    }

    public String serialize() {
        final var out = new StringBuilder();
        for (final var pair : list) {
            if (!out.isEmpty()) {
                out.append('&');
            }
            out.append(Percent.encodeForm(pair[0])).append('=').append(Percent.encodeForm(pair[1]));
        }
        return out.toString();
    }

    void update() {
        if (url != null) {
            final var serialized = serialize();
            url.setQuery(serialized.isEmpty() ? null : serialized);
        }
    }

    void append(String name, String value) {
        list.add(new String[]{name, value});
        update();
    }

    void delete(String name, String value) {
        list.removeIf(pair -> pair[0].equals(name) && (value == null || pair[1].equals(value)));
        update();
    }

    String get(String name) {
        for (final var pair : list) {
            if (pair[0].equals(name)) {
                return pair[1];
            }
        }
        return null;
    }

    List<String> getAll(String name) {
        final var values = new ArrayList<String>();
        for (final var pair : list) {
            if (pair[0].equals(name)) {
                values.add(pair[1]);
            }
        }
        return values;
    }

    boolean has(String name, String value) {
        return list.stream().anyMatch(pair -> pair[0].equals(name) && (value == null || pair[1].equals(value)));
    }

    void set(String name, String value) {
        var found = false;
        final var iterator = list.iterator();
        while (iterator.hasNext()) {
            final var pair = iterator.next();
            if (!pair[0].equals(name)) {
                continue;
            }
            if (found) {
                iterator.remove();
            } else {
                pair[1] = value;
                found = true;
            }
        }
        if (!found) {
            list.add(new String[]{name, value});
        }
        update();
    }

    void sort() {
        list.sort(Comparator.comparing(pair -> pair[0]));
        update();
    }
}
