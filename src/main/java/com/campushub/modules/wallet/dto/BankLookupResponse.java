package com.campushub.modules.wallet.dto;

public class BankLookupResponse {

    private boolean verified;
    private String accountName;
    private String bankCode;
    private String accountNumber;
    private String message;

    public BankLookupResponse() {
    }

    public BankLookupResponse(boolean verified, String accountName, String bankCode, String accountNumber, String message) {
        this.verified = verified;
        this.accountName = accountName;
        this.bankCode = bankCode;
        this.accountNumber = accountNumber;
        this.message = message;
    }

    public boolean isVerified() {
        return verified;
    }

    public void setVerified(boolean verified) {
        this.verified = verified;
    }

    public String getAccountName() {
        return accountName;
    }

    public void setAccountName(String accountName) {
        this.accountName = accountName;
    }

    public String getBankCode() {
        return bankCode;
    }

    public void setBankCode(String bankCode) {
        this.bankCode = bankCode;
    }

    public String getAccountNumber() {
        return accountNumber;
    }

    public void setAccountNumber(String accountNumber) {
        this.accountNumber = accountNumber;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
