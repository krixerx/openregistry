package com.openregistry.backend.casehistory;

/** Published when something an applicant can see on a case was stored; handled after commit. */
public record CaseChanged(String processInstanceId) {}
