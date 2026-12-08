package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class CreateUserRequest extends PermissionsRequest {
    private String password;

    public CreateUserRequest() {
        super(OperationType.CREATE_USER);
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

}
