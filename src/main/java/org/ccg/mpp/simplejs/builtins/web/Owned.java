package org.ccg.mpp.simplejs.builtins.web;

import org.ccg.mpp.simplejs.values.JsObject;

interface Owned {
    void attach(JsObject self);
}
