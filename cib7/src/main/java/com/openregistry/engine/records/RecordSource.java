package com.openregistry.engine.records;

import java.util.Map;
import org.cibseven.bpm.engine.delegate.VariableScope;

/** Where documents get the calling case's record from: {@link CaseRecords}, or a test's stub. */
@FunctionalInterface
public interface RecordSource {

  Map<String, Object> get(VariableScope execution);
}
