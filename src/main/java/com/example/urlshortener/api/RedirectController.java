package com.example.urlshortener.api;

import com.example.urlshortener.domain.RedirectService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** Public redirect. GET counts a click, HEAD never does. */
@RestController
public class RedirectController {

    private final RedirectService redirects;

    public RedirectController(RedirectService redirects) {
        this.redirects = redirects;
    }

    @GetMapping("/{code}")
    public ResponseEntity<Void> follow(@PathVariable String code) {
        return found(redirects.resolve(code, true));
    }

    @RequestMapping(value = "/{code}", method = RequestMethod.HEAD)
    public ResponseEntity<Void> peek(@PathVariable String code) {
        return found(redirects.resolve(code, false));
    }

    private static ResponseEntity<Void> found(String url) {
        return ResponseEntity.status(302)
                .header(HttpHeaders.LOCATION, url)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .build();
    }
}
