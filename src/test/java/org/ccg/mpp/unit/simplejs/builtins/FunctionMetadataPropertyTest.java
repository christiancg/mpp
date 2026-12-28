package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsString;
import org.junit.jupiter.api.Test;

// Deleting a builtin's `name`/`length` uncovers Function.prototype's own non-writable ones, which then
// block a later plain assignment - the always-strict engine matches Node's strict-mode semantics here.
public class FunctionMetadataPropertyTest {
    private static boolean bool(String source) {
        return ((JsBoolean) Interpreter.run(source)).getValue();
    }

    private static String str(String source) {
        return ((JsString) Interpreter.run(source)).getValue();
    }

    @Test
    public void test_native_function_name_write_is_rejected() {
        assertTrue(bool("var threw = false; "
                + "try { Array.name = 'X'; } catch (e) { threw = e instanceof TypeError; } threw"));
        assertEquals("Array", str("Array.name"));
    }

    @Test
    public void test_native_function_length_write_is_rejected() {
        assertTrue(bool("var threw = false; "
                + "try { Array.length = 5; } catch (e) { threw = e instanceof TypeError; } threw"));
    }

    @Test
    public void test_user_function_name_and_length_write_is_rejected() {
        assertTrue(bool("function f(a, b) {} var threw = false; "
                + "try { f.name = 'x'; } catch (e) { threw = e instanceof TypeError; } threw"));
        assertTrue(bool("function f(a, b) {} var threw = false; "
                + "try { f.length = 5; } catch (e) { threw = e instanceof TypeError; } threw"));
    }

    @Test
    public void test_delete_removes_own_property_then_reads_through_function_prototype() {
        assertTrue(bool("delete Array.name"));
        assertFalse(bool("delete Array.name; Object.prototype.hasOwnProperty.call(Array, 'name')"));
        // Function.prototype's own "name" (="") is what Array.name reads as after the delete, and it is
        // non-writable, so a later plain assignment is rejected rather than creating a new own property.
        assertEquals("", str("delete Array.name; Array.name"));
        assertTrue(bool("delete Array.name; var threw = false; "
                + "try { Array.name = 'reassigned'; } catch (e) { threw = e instanceof TypeError; } threw"));
        assertEquals("", str("delete Array.name; try { Array.name = 'reassigned'; } catch (e) {} Array.name"));
        assertFalse(bool("delete Array.name; try { Array.name = 'reassigned'; } catch (e) {} "
                + "Object.prototype.hasOwnProperty.call(Array, 'name')"));
    }

    @Test
    public void test_a_builtin_constructor_prototype_cannot_be_reassigned() {
        for (final var name : new String[]{"Error", "Function", "Object", "RegExp", "String", "Array", "Iterator",
                "Map"}) {
            for (final var value : new String[]{"function () {}", "{}", "5", "undefined"}) {
                assertEquals("TypeError:true",
                        str("const before = " + name + ".prototype; let outcome = 'none'; try { " + name
                                + ".prototype = " + value + "; } catch (e) { outcome = e.name; } outcome + ':' + ("
                                + name + ".prototype === before)"),
                        name + " " + value);
            }
        }
        assertEquals("Cannot assign to read only property 'prototype' of object",
                str("let message; try { Error.prototype = {}; } catch (e) { message = e.message; } message"));
    }

    @Test
    public void test_a_function_without_a_prototype_gets_an_ordinary_property() {
        assertEquals("true,true,1", str("""
                const bound = (function () {}).bind();
                bound.prototype = { a: 1 };
                const descriptor = Object.getOwnPropertyDescriptor(bound, 'prototype');
                [descriptor.writable, descriptor.enumerable, bound.prototype.a].join(',')
                """));
        assertEquals("5", str("const method = [].map; method.prototype = 5; String(method.prototype)"));
    }

    @Test
    public void test_a_script_function_prototype_stays_assignable() {
        assertTrue(bool("function F() {} const proto = { a: 1 }; F.prototype = proto; new F().a === 1"));
    }
}
