package org.ccg.mpp.unit.simplejs.builtins.path;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.junit.jupiter.api.Test;

public class PathModuleTest {
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);

    private static String run(String specifier, String body) {
        final var result = simpleJs.run("import path from '" + specifier + "';\n" + body, SimpleHostBindings.empty());
        if (result.isError()) {
            return result.getErrorName() + ": " + result.getErrorMessage();
        }
        return result.getValue().asJsonString().getValue();
    }

    @Test
    public void test_every_function_is_wired() {
        assertEquals("/foo/bar/baz/asdf|/b|/a/b/|true,false|/a|b|.c|../c|" + "/x/y.z|y.z|b",
                run("path", "return [path.join('/foo', 'bar', 'baz/asdf', 'quux', '..'), path.resolve('a', '../../..',"
                        + " 'b'), path.normalize('/a//b/'), [path.isAbsolute('/a'), path.isAbsolute('a')],"
                        + " path.dirname('/a/b'), path.basename('/a/b.c', '.c'), path.extname('a.b.c'),"
                        + " path.relative('/a/b', '/a/c'), path.format(path.parse('/x/y.z')), path.parse('/x/y.z').base,"
                        + " path.toNamespacedPath('b')].join('|');"));
    }

    @Test
    public void test_resolve_with_no_arguments_is_the_project_root() {
        assertEquals("/", run("path", "return path.resolve();"));
    }

    @Test
    public void test_constants_posix_and_no_win32() {
        assertEquals("/|:|true|undefined", run("node:path",
                "return [path.sep, path.delimiter, path.posix === path," + " typeof path.win32].join('|');"));
    }

    @Test
    public void test_every_alias_is_the_same_module() {
        assertEquals("true", run("path/posix", "const a = await import('node:path/posix');"
                + " const b = await import('node:path'); return String(a.default === path && b.default === path);"));
    }

    @Test
    public void test_named_imports() {
        final var result = simpleJs.run("import { join, sep } from 'path'; return join('a', 'b') + sep;",
                SimpleHostBindings.empty());
        assertEquals("a/b/", result.getValue().asJsonString().getValue());
    }

    @Test
    public void test_a_non_string_argument_is_a_type_error() {
        assertEquals("TypeError ERR_INVALID_ARG_TYPE|TypeError ERR_INVALID_ARG_TYPE|TypeError ERR_INVALID_ARG_TYPE",
                run("path", "const codes = []; for (const call of [() => path.join(1), () => path.relative('/a', 2),"
                        + " () => path.format('x')]) { try { call(); } catch (e) { codes.push(e.name + ' ' + e.code);"
                        + " } } return codes.join('|');"));
        assertEquals("The \"path\" argument must be of type string. Received type number (1)",
                run("path", "try { path.basename(1); } catch (e) { return e.message; }"));
    }
}
