package com.openregistry.documents.records;

import com.openregistry.documents.records.DocumentFiling.Filed;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** The id of a filed document: 201 for a new one, 200 when a repeated request finds the first. */
public record FiledResponse(String id) {

  public static ResponseEntity<FiledResponse> of(Filed filed) {
    return ResponseEntity.status(filed.created() ? HttpStatus.CREATED : HttpStatus.OK)
        .body(new FiledResponse(filed.document().getId()));
  }
}
