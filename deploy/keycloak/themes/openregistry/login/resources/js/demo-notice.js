/* Warns on the registration and "verify your email" pages that the demo sends all mail
   to one inbox anyone can open. A script, so the theme need not copy the page
   templates of Keycloak. */
(function () {
  "use strict";

  // Another deployment sets its own inbox here. Locally it is the `dev` profile of compose.
  var MAILPIT_PUBLIC_URL = "https://companylab.ai/mailpit/";
  var host = window.location.hostname;
  var isLocal = host === "localhost" || host === "127.0.0.1";
  var mailUrl = isLocal ? "http://localhost:9901/" : MAILPIT_PUBLIC_URL;

  // template.ftl sets <html lang>.
  var lang = (document.documentElement.getAttribute("lang") || "en").toLowerCase();
  var COPY = {
    ar: {
      title: "بيئة تجريبية",
      registerBody:
        "هذا عرض تجريبي عام. تُرسَل رسائل الإشعارات إلى صندوق بريد تجريبي مشترك يمكن لأي شخص الاطلاع عليه — يُرجى عدم إدخال بيانات شخصية حقيقية.",
      verifyBody:
        "هذا عرض تجريبي عام. أُرسِلت رسالة التحقق إلى صندوق بريد تجريبي مشترك يمكن لأي شخص الاطلاع عليه؛ يُرجى عدم استخدام بيانات شخصية حقيقية.",
      openInbox: "افتح صندوق البريد التجريبي"
    },
    es: {
      title: "Entorno de demostración",
      registerBody:
        "Esta es una demostración pública. Los correos de notificación llegan a una bandeja de prueba compartida que cualquier persona puede leer. No ingrese datos personales reales.",
      verifyBody:
        "Esta es una demostración pública. El correo de verificación llegó a una bandeja de prueba compartida que cualquier persona puede leer. No utilice datos personales reales.",
      openInbox: "Abrir la bandeja de prueba"
    },
    en: {
      title: "Demo environment",
      registerBody:
        "This is a public demo. Notification emails go to a shared test inbox that anyone can read — please don’t enter real personal data.",
      verifyBody:
        "This is a public demo. The verification email was delivered to a shared test inbox that anyone can read — please don’t use real personal data.",
      openInbox: "Open the demo inbox"
    }
  };
  var T = COPY[lang.slice(0, 2)] || COPY.en;

  function buildNotice(body, withLink) {
    var box = document.createElement("div");
    box.className = "openregistry-demo-notice";
    box.setAttribute("role", "note");

    var strong = document.createElement("strong");
    strong.className = "openregistry-demo-notice__title";
    strong.textContent = T.title;
    box.appendChild(strong);

    var p = document.createElement("p");
    p.className = "openregistry-demo-notice__body";
    p.textContent = body;
    box.appendChild(p);

    if (withLink) {
      var a = document.createElement("a");
      a.className = "openregistry-demo-notice__link";
      a.href = mailUrl;
      a.target = "_blank";
      a.rel = "noopener noreferrer";
      a.textContent = T.openInbox;
      box.appendChild(a);
    }
    return box;
  }

  function enhanceRegister() {
    var form = document.getElementById("kc-register-form");
    if (!form) return false;
    var email =
      form.querySelector("#email") ||
      form.querySelector('input[name="email"]') ||
      form.querySelector('input[type="email"]');
    if (!email) return false;

    // After the email field, or after its wrapper if PatternFly renames the class.
    var group =
      email.closest('[class*="form__group"]') ||
      email.closest(".form-group") ||
      email.parentElement;
    group.insertAdjacentElement("afterend", buildNotice(T.registerBody, false));
    return true;
  }

  function enhanceVerifyEmail() {
    // The page has no name of its own, so match three signs of it.
    var content = document.getElementById("kc-content-wrapper") || document.body;
    var hasInputs = content.querySelector(
      'input[type="text"], input[type="password"], input[type="email"]'
    );
    if (hasInputs) return false;
    var instruction = content.querySelector(".instruction");
    var resendLink = content.querySelector('a[href*="login-actions"]');
    if (!instruction || !resendLink || instruction.textContent.indexOf("@") === -1) {
      return false;
    }
    instruction.insertAdjacentElement(
      "beforebegin",
      buildNotice(T.verifyBody, true)
    );
    return true;
  }

  function run() {
    if (enhanceRegister()) return;
    enhanceVerifyEmail();
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", run);
  } else {
    run();
  }
})();
