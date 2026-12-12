package com.campushub.modules.locker.dto;

public class KioskDeviceCommandResponse {
    private boolean hasCommand;
    private String commandId;
    private String commandType; // "OPEN_COMPARTMENT", "CANCEL_SESSION"
    private Long lockerId;
    private Long compartmentId;
    private String compartmentCode;
    private String actionType; // "BUYER_PICKUP", "RETURN_PICKUP", "SELLER_DEPOSIT", "RETURN_DEPOSIT"
    private String sessionToken;
    private String orderNumber;
    private String productTitle;
    private String timestamp;

    public KioskDeviceCommandResponse() {
    }

    public boolean isHasCommand() {
        return hasCommand;
    }

    public void setHasCommand(boolean hasCommand) {
        this.hasCommand = hasCommand;
    }

    public String getCommandId() {
        return commandId;
    }

    public void setCommandId(String commandId) {
        this.commandId = commandId;
    }

    public String getCommandType() {
        return commandType;
    }

    public void setCommandType(String commandType) {
        this.commandType = commandType;
    }

    public Long getLockerId() {
        return lockerId;
    }

    public void setLockerId(Long lockerId) {
        this.lockerId = lockerId;
    }

    public Long getCompartmentId() {
        return compartmentId;
    }

    public void setCompartmentId(Long compartmentId) {
        this.compartmentId = compartmentId;
    }

    public String getCompartmentCode() {
        return compartmentCode;
    }

    public void setCompartmentCode(String compartmentCode) {
        this.compartmentCode = compartmentCode;
    }

    public String getActionType() {
        return actionType;
    }

    public void setActionType(String actionType) {
        this.actionType = actionType;
    }

    public String getSessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String sessionToken) {
        this.sessionToken = sessionToken;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public void setOrderNumber(String orderNumber) {
        this.orderNumber = orderNumber;
    }

    public String getProductTitle() {
        return productTitle;
    }

    public void setProductTitle(String productTitle) {
        this.productTitle = productTitle;
    }

    public String getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(String timestamp) {
        this.timestamp = timestamp;
    }
}
