package com.g1.msidentiteins.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.HtmlUtils;

/**
 * Shared shell of the login pages. The colours, type and logo follow the space-selector portal
 * (Douae Moeniss). Assets stay under {@code /login/**} so the gateway forwards them with the
 * pages and needs no new route.
 */
final class LoginChrome {

    private LoginChrome() {
    }

    static String page(HttpServletRequest request, String title, String body) {
        String asset = request.getContextPath() + "/login/";
        return """
                <!doctype html>
                <html lang="fr">
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1" />
                  <meta name="theme-color" content="#F5F8FC" />
                  <title>{{title}} · Smart Health Nation</title>
                  <link rel="stylesheet" href="{{asset}}portal.css" />
                  <script>
                    (function () {
                      var saved = localStorage.getItem("shn-theme");
                      var theme = saved === "light" || saved === "dark" ? saved
                        : (matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light");
                      document.documentElement.dataset.theme = theme;
                    })();
                  </script>
                </head>
                <body>
                <main class="portal-page">
                  <header class="topbar">
                    <div class="topbar-content">
                      <div class="header-brand">
                        <img class="brand-logo" src="{{asset}}logo.png" alt="Maroc Smart Health Nation" />
                        <div class="brand-copy"><span>Plateforme hospitalière nationale · Maroc 2030</span></div>
                      </div>
                      <button class="icon-button" id="theme" type="button" aria-label="Changer de thème">
                        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20.2 15.1A8.3 8.3 0 0 1 8.9 3.8 8.5 8.5 0 1 0 20.2 15.1Z" /></svg>
                      </button>
                    </div>
                  </header>
                  <section class="login-stage">
                    <div class="login-card">
                      {{body}}
                    </div>
                  </section>
                </main>
                <script>
                  document.getElementById("theme").addEventListener("click", function () {
                    var next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
                    document.documentElement.dataset.theme = next;
                    localStorage.setItem("shn-theme", next);
                  });
                </script>
                </body>
                </html>
                """
                .replace("{{title}}", HtmlUtils.htmlEscape(title))
                .replace("{{asset}}", asset)
                .replace("{{body}}", body);
    }
}
