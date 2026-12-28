package com.openregistry.engine.documents;

import com.openregistry.engine.ReservedBeansPlugin;
import com.openregistry.engine.language.CaseLanguage;
import com.openregistry.engine.language.Languages;
import com.openregistry.engine.records.RecordSource;
import freemarker.cache.ClassTemplateLoader;
import freemarker.core.TemplateClassResolver;
import freemarker.template.Configuration;
import freemarker.template.TemplateException;
import freemarker.template.TemplateExceptionHandler;
import freemarker.template.TemplateNotFoundException;
import java.io.IOException;
import java.io.StringWriter;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.cibseven.bpm.engine.delegate.VariableScope;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * The bean {@code documents}: renders the PDF documents and email bodies in the case's language for
 * the payload templates, which cannot include files (docs/cib7.md).
 */
@Component("documents")
public class DocumentRenderer {

  private static final Pattern NAME = Pattern.compile("^[a-z0-9][a-z0-9-]{0,62}$");

  private static final Pattern WHITESPACE_OR_CONTROL = Pattern.compile("[\\p{Cc}\\p{Z}]+");

  /** The outbound addresses stay out. */
  private static final String[] BEANS = {"frontendBaseUrl", "links"};

  private final Configuration configuration;
  private final Function<String, Object> beans;
  private final Languages languages;
  private final Map<String, Map<String, Object>> brands;
  private final DocumentMarks marks = new DocumentMarks();

  @Autowired
  public DocumentRenderer(ApplicationContext applicationContext) {
    this(
        name -> applicationContext.containsBean(name) ? applicationContext.getBean(name) : null,
        "documents",
        "branding",
        Languages.configured());
  }

  /** For tests. */
  public DocumentRenderer(Function<String, Object> beans, String documentsRoot, String brandRoot) {
    this(beans, documentsRoot, brandRoot, Languages.configured());
  }

  /** For tests. */
  public DocumentRenderer(
      Function<String, Object> beans, String documentsRoot, String brandRoot, Languages languages) {
    this.beans = beans;
    this.languages = languages;
    DocumentBrand brand = new DocumentBrand(brandRoot);
    Map<String, Map<String, Object>> byLanguage = new LinkedHashMap<>();
    for (String language : languages.all()) {
      byLanguage.put(language, Collections.unmodifiableMap(brand.model(language)));
    }
    this.brands = Map.copyOf(byLanguage);
    Configuration c = new Configuration(Configuration.VERSION_2_3_35);
    c.setTemplateLoader(new ClassTemplateLoader(DocumentRenderer.class, "/" + documentsRoot));
    c.setTemplateLookupStrategy(new LanguageLookupStrategy());
    c.setDefaultEncoding("UTF-8");
    // A year prints as 2019, not 2,019.
    c.setLocale(Locale.US);
    c.setNumberFormat("computer");
    c.setRecognizeStandardFileExtensions(true);
    c.setNewBuiltinClassResolver(TemplateClassResolver.ALLOWS_NOTHING_RESOLVER);
    c.setAPIBuiltinEnabled(false);
    c.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
    c.setLogTemplateExceptions(false);
    c.setWrapUncheckedExceptions(true);
    c.setFallbackOnNullLoopVariable(false);
    this.configuration = c;
  }

  public String html(String name, VariableScope execution) {
    return render("pdf/" + checked(name) + ".ftlh", execution, null);
  }

  /** For a document whose language the law sets, not the case. */
  public String html(String name, String language, VariableScope execution) {
    return render("pdf/" + checked(name) + ".ftlh", execution, language);
  }

  /** A subject comes back as one line, or a line break in a name could add a mail header. */
  public String text(String name, VariableScope execution) {
    String text = render("email/" + checked(name) + ".ftl", execution, null);
    return name.endsWith("-subject") ? oneLine(text) : text;
  }

  private static String oneLine(String text) {
    return WHITESPACE_OR_CONTROL.matcher(text).replaceAll(" ").strip();
  }

  private static String checked(String name) {
    if (name == null || !NAME.matcher(name).matches()) {
      throw new IllegalArgumentException("Document name must be lowercase-kebab: " + name);
    }
    return name;
  }

  private String render(String path, VariableScope execution, String forced) {
    Map<String, Object> model = new HashMap<>(execution.getVariables());
    for (String name : BEANS) {
      Object bean = ReservedBeansPlugin.RESERVED_NAMES.contains(name) ? beans.apply(name) : null;
      if (bean != null) {
        model.put(name, bean);
      }
    }
    String language = language(forced != null ? forced : model.get(CaseLanguage.VARIABLE));
    model.put("execution", execution);
    if (ReservedBeansPlugin.RESERVED_NAMES.contains("records")
        && beans.apply("records") instanceof RecordSource records) {
      model.put(
          "record", new LazyRecord(() -> records.get(execution), configuration.getObjectWrapper()));
    }
    model.put("brand", brands.get(language));
    model.put("marks", marks);
    model.put(CaseLanguage.VARIABLE, language);
    Object condition = "en".equals(language) ? null : language;
    StringWriter out = new StringWriter();
    try {
      configuration
          .getTemplate(path, Locale.US, condition, "UTF-8", true, false)
          .process(model, out);
    } catch (TemplateNotFoundException e) {
      if (condition == null) {
        throw new IllegalStateException("Document " + path + " not found", e);
      }
      throw new IllegalStateException(
          "Document "
              + path
              + " has no "
              + language
              + " variant: "
              + LanguageLookupStrategy.variant(e.getTemplateName(), language)
              + " is missing",
          e);
    } catch (IOException | TemplateException e) {
      throw new IllegalStateException("Document " + path + " failed to render", e);
    }
    return out.toString();
  }

  private String language(Object caseLanguage) {
    if (caseLanguage instanceof String value && languages.all().contains(value)) {
      return value;
    }
    return languages.defaultLanguage();
  }
}
