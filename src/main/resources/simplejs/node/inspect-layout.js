function createInspectLayout() {
    function isBelowBreakLength(ctx, output, start, base) {
        let total = output.length + start;
        if (total + output.length > ctx.breakLength) {
            return false;
        }
        for (const entry of output) {
            total += entry.length;
            if (total > ctx.breakLength) {
                return false;
            }
        }
        return base === "" || !base.includes("\n");
    }

    function groupArrayElements(ctx, output, value) {
        let totalLength = 0;
        let maxLength = 0;
        let outputLength = output.length;
        if (ctx.maxArrayLength < output.length) {
            outputLength -= 1;
        }
        const separatorSpace = 2;
        const dataLen = [];
        for (let index = 0; index < outputLength; index += 1) {
            const length = output[index].length;
            dataLen.push(length);
            totalLength += length + separatorSpace;
            maxLength = Math.max(maxLength, length);
        }
        const actualMax = maxLength + separatorSpace;
        if (actualMax * 3 + ctx.indentationLvl < ctx.breakLength
            && (totalLength / actualMax > 5 || maxLength <= 6)) {
            const averageBias = Math.sqrt(actualMax - totalLength / output.length);
            const biasedMax = Math.max(actualMax - 3 - averageBias, 1);
            const columns = Math.min(Math.round(Math.sqrt(2.5 * biasedMax * outputLength) / biasedMax),
                Math.floor((ctx.breakLength - ctx.indentationLvl) / actualMax), ctx.compact * 4, 15);
            if (columns <= 1) {
                return output;
            }
            const maxLineLength = [];
            for (let column = 0; column < columns; column += 1) {
                let lineLength = 0;
                for (let index = column; index < output.length; index += columns) {
                    lineLength = Math.max(lineLength, dataLen[index] ?? 0);
                }
                maxLineLength.push(lineLength + separatorSpace);
            }
            const numeric = value !== undefined && Array.from({ length: outputLength }, (_, index) => value[index])
                .every((item) => typeof item === "number" || typeof item === "bigint");
            const grouped = [];
            for (let row = 0; row < outputLength; row += columns) {
                const max = Math.min(row + columns, outputLength);
                let line = "";
                let index = row;
                for (; index < max - 1; index += 1) {
                    const cell = `${output[index]}, `;
                    line += numeric ? cell.padStart(maxLineLength[index - row]) : cell.padEnd(maxLineLength[index - row]);
                }
                line += numeric ? output[index].padStart(maxLineLength[index - row] - separatorSpace) : output[index];
                grouped.push(line);
            }
            if (ctx.maxArrayLength < output.length) {
                grouped.push(output[outputLength]);
            }
            return grouped;
        }
        return output;
    }

    function reduceToSingleString(ctx, output, base, braces, isArrayLike, level, value) {
        let entries = output;
        if (isArrayLike && output.length > 6) {
            entries = groupArrayElements(ctx, output, value);
        }
        if (ctx.currentDepth - level < ctx.compact && entries.length === output.length) {
            const start = entries.length + ctx.indentationLvl + braces[0].length + base.length + 10;
            if (isBelowBreakLength(ctx, entries, start, base)) {
                const joined = entries.join(", ");
                if (!joined.includes("\n")) {
                    return `${base ? `${base} ` : ""}${braces[0]} ${joined} ${braces[1]}`;
                }
            }
        }
        const indentation = `\n${" ".repeat(ctx.indentationLvl)}`;
        return `${base ? `${base} ` : ""}${braces[0]}${indentation}  ${entries.join(`,${indentation}  `)}${indentation}`
            + braces[1];
    }

    return { reduceToSingleString };
}
