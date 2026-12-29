package com.istlgroup.istl_group_crm_backend.wrapperClasses;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/** Performance Security / PBG DTO. Numbers and dates travel as String, like TenderWrapper. */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class TenderPerformanceSecurityWrapper {
    private Long id;
    private Long tenderId;
    private String instrumentType;
    private String amount;
    private String bgNumber;
    private String issuingBank;
    private String issuingBranch;
    private String beneficiaryName;
    private String issueDate;
    private String validTill;
    private String claimPeriodTill;
    private String paidFromAccount;
    private String referenceNo;
    private String status;
    private String submittedDate;
    private String releasedDate;
    private String releasedAmount;
    private String notes;
    // read-only
    private String fileName;
    private String fileType;
    private Long fileSize;
    private String createdAt;
    private String updatedAt;
}
