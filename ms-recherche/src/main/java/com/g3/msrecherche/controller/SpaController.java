package com.g3.msrecherche.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Sert l'application React (recherche-ui) embarquée dans le jar : toutes les routes
 * côté client renvoient index.html, le routage étant ensuite pris en charge par le
 * navigateur (BrowserRouter). Le bundle est copié dans classpath:/static/ au build
 * (voir Dockerfile).
 */
@Controller
public class SpaController {

    @GetMapping({"/auth/callback", "/chercheur", "/chercheur/**", "/comite", "/comite/**"})
    public String index() {
        return "forward:/index.html";
    }
}
