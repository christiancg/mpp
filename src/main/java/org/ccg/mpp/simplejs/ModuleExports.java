package org.ccg.mpp.simplejs;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.simplejs.nodes.ExportNamedDeclaration;
import org.ccg.mpp.simplejs.nodes.ExportSpecifier;
import org.ccg.mpp.simplejs.nodes.FunctionDeclaration;
import org.ccg.mpp.simplejs.nodes.Identifier;
import org.ccg.mpp.simplejs.nodes.JsNode;
import org.ccg.mpp.simplejs.nodes.StringLiteral;
import org.ccg.mpp.simplejs.nodes.VariableDeclaration;

public final class ModuleExports {
    private ModuleExports() {
    }

    public static List<String> namesOf(CompiledScript compiled) {
        final var names = new LinkedHashSet<String>();
        for (final var statement : compiled.program().getBody()) {
            if (statement instanceof ExportNamedDeclaration declaration) {
                addDeclared(declaration.getDeclaration(), names);
                for (final var specifier : declaration.getSpecifiers()) {
                    addExported(specifier, names);
                }
            }
        }
        return List.copyOf(names);
    }

    private static void addDeclared(JsNode declaration, Set<String> names) {
        if (declaration instanceof FunctionDeclaration function && function.getName() != null) {
            names.add(function.getName().getName());
        } else if (declaration instanceof VariableDeclaration variables) {
            for (final var declarator : variables.getDeclarations()) {
                if (declarator.getId() instanceof Identifier identifier) {
                    names.add(identifier.getName());
                }
            }
        }
    }

    private static void addExported(ExportSpecifier specifier, Set<String> names) {
        final var exported = specifier.getExported();
        if (exported instanceof Identifier identifier) {
            names.add(identifier.getName());
        } else if (exported instanceof StringLiteral literal) {
            names.add(literal.getValue());
        }
    }
}
