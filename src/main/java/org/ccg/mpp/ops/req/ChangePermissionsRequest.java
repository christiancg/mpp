package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class ChangePermissionsRequest extends PermissionsRequest {

    public ChangePermissionsRequest() {
        super(OperationType.CHANGE_PERMISSIONS);
    }

}
