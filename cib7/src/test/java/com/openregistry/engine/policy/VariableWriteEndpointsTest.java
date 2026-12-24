package com.openregistry.engine.policy;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.ws.rs.HttpMethod;
import jakarta.ws.rs.Path;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.cibseven.bpm.engine.rest.dto.VariableValueDto;
import org.cibseven.bpm.engine.rest.impl.DefaultProcessEngineRestServiceImpl;
import org.cibseven.bpm.engine.rest.sub.VariableResource;
import org.junit.jupiter.api.Test;

/**
 * Finds the endpoints that accept variables in the engine's own REST classes, so an engine upgrade
 * that adds one fails here until {@link VariableWritePolicyFilter} covers it.
 */
class VariableWriteEndpointsTest {

  private static final Set<String> READING = Set.of("GET", "HEAD", "OPTIONS");

  /** They take variables as input to an answer and store none. */
  private static final List<Pattern> STORE_NOTHING =
      List.of(
          Pattern.compile("^POST /decision-definition/.+/evaluate$"),
          Pattern.compile("^POST /migration/(generate|validate)$"));

  @Test
  void everyEndpointThatAcceptsVariablesIsCoveredByTheFilter() {
    Set<String> endpoints = variableEndpoints();

    assertThat(endpoints)
        .contains(
            "POST /task/x/complete",
            "PUT /process-instance/x/variables/x",
            "DELETE /task/x/variables/x",
            "POST /execution/x/ad-hoc-activities/activate",
            "POST /execution/x/ad-hoc-activities/complete");
    assertThat(endpoints)
        .filteredOn(e -> STORE_NOTHING.stream().noneMatch(p -> p.matcher(e).matches()))
        .allSatisfy(e -> assertThat(covered(e)).as(e).isTrue());
  }

  private static boolean covered(String endpoint) {
    String path = endpoint.substring(endpoint.indexOf(' ') + 1);
    Stream<Pattern> checked =
        endpoint.startsWith("POST ")
            ? Stream.of(
                VariableWritePolicyFilter.TASK_FORM,
                VariableWritePolicyFilter.TASK_DRAFT,
                VariableWritePolicyFilter.START_BY_KEY,
                VariableWritePolicyFilter.START_BY_ID)
            : Stream.empty();
    return Stream.concat(checked, VariableWritePolicyFilter.ADMIN_ONLY.stream())
        .anyMatch(p -> p.matcher(path).matches());
  }

  private static Set<String> variableEndpoints() {
    Set<String> found = new TreeSet<>();
    collect(DefaultProcessEngineRestServiceImpl.class, "", found, new ArrayDeque<>());
    return found;
  }

  private static void collect(
      Class<?> resource, String prefix, Set<String> found, Deque<Class<?>> above) {
    if (above.contains(resource)) {
      return;
    }
    above.push(resource);
    for (Method method : resource.getMethods()) {
      Path path = method.getAnnotation(Path.class);
      String full = path == null ? prefix : join(prefix, path.value());
      String verb = verb(method);
      if (verb == null) {
        if (path != null) {
          collect(method.getReturnType(), full, found, above);
        }
      } else if (!READING.contains(verb) && writesVariables(resource, method)) {
        found.add(verb + " " + full);
      }
    }
    above.pop();
  }

  private static String join(String prefix, String path) {
    String filled = path.replaceAll("\\{[^/]*}", "x").replaceAll("^/|/$", "");
    return filled.isEmpty() ? prefix : prefix + "/" + filled;
  }

  private static String verb(Method method) {
    for (Annotation annotation : method.getAnnotations()) {
      HttpMethod verb = annotation.annotationType().getAnnotation(HttpMethod.class);
      if (verb != null) {
        return verb.value();
      }
    }
    return null;
  }

  /** A {@link VariableResource} also deletes variables and takes them as a file. */
  private static boolean writesVariables(Class<?> resource, Method method) {
    return VariableResource.class.isAssignableFrom(resource)
        || Stream.of(method.getGenericParameterTypes())
            .anyMatch(type -> holdsVariables(type, new HashSet<>()));
  }

  private static boolean holdsVariables(Type type, Set<Type> seen) {
    if (!seen.add(type)) {
      return false;
    }
    if (type instanceof ParameterizedType generic) {
      return holdsVariables(generic.getRawType(), seen)
          || Stream.of(generic.getActualTypeArguments()).anyMatch(t -> holdsVariables(t, seen));
    }
    if (!(type instanceof Class<?> c)) {
      return false;
    }
    if (VariableValueDto.class.isAssignableFrom(c)) {
      return true;
    }
    for (Class<?> k = c;
        k != null && k.getName().startsWith("org.cibseven.");
        k = k.getSuperclass()) {
      for (Field field : k.getDeclaredFields()) {
        if (holdsVariables(field.getGenericType(), seen)) {
          return true;
        }
      }
    }
    return false;
  }
}
