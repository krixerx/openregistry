package com.openregistry.engine.records;

import java.util.Map;
import org.cibseven.bpm.engine.delegate.VariableScope;

/** Where a document gets its case's record from. */
@FunctionalInterface
public interface RecordSource {

  Map<String, Object> get(VariableScope execution);
}
