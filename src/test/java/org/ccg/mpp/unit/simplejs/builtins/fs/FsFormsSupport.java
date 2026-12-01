package org.ccg.mpp.unit.simplejs.builtins.fs;

final class FsFormsSupport {
    static final String SETUP = "fs.mkdirSync('/dir'); fs.writeFileSync('/dir/a.txt', 'abc');";
    static final String[][] CALLS = {{"readFile", "'/dir/a.txt', 'utf8'"}, {"writeFile", "'/w.txt', 'w'"},
            {"appendFile", "'/w.txt', 'x'"}, {"stat", "'/dir'"}, {"lstat", "'/dir/a.txt'"}, {"readdir", "'/dir'"},
            {"mkdir", "'/m/n', { recursive: true }"}, {"copyFile", "'/dir/a.txt', '/copy.txt'"},
            {"rename", "'/copy.txt', '/moved.txt'"}, {"access", "'/moved.txt'"}, {"unlink", "'/moved.txt'"},
            {"rmdir", "'/m/n'"}, {"rm", "'/m', { recursive: true }"}};

    private FsFormsSupport() {
    }
}
