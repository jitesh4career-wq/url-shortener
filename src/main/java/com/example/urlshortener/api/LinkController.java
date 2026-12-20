package com.example.urlshortener.api;

import com.example.urlshortener.api.dto.CreateLinkRequest;
import com.example.urlshortener.api.dto.CreateLinkResponse;
import com.example.urlshortener.api.dto.LinkDetailsResponse;
import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.domain.LinkRow;
import com.example.urlshortener.domain.LinkService;
import java.net.URI;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Authenticated link management. The client id is set by {@link ApiKeyFilter}. */
@RestController
@RequestMapping("/api/v1/urls")
public class LinkController {

    private final LinkService links;
    private final AppProperties props;

    public LinkController(LinkService links, AppProperties props) {
        this.links = links;
        this.props = props;
    }

    @PostMapping
    public ResponseEntity<CreateLinkResponse> create(@RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) UUID clientId,
                                                     @RequestAttribute(name = ApiKeyFilter.GUEST_ATTRIBUTE, required = false)
                                                     Boolean guest,
                                                     @RequestBody CreateLinkRequest body) {
        LinkRow row = links.create(clientId, body.url(), body.alias(), Boolean.TRUE.equals(guest));
        URI location = URI.create(props.publicBaseUrl() + "/api/v1/urls/" + row.code());
        return ResponseEntity.created(location).body(new CreateLinkResponse(row.code(), shortUrl(row.code()), row.url(),
                DateTimeFormatter.ISO_INSTANT.format(row.createdAt())));
    }

    @GetMapping("/{code}")
    public LinkDetailsResponse details(@RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) UUID clientId,
                                       @PathVariable String code) {
        LinkRow row = links.details(clientId, code);
        return new LinkDetailsResponse(row.code(), shortUrl(row.code()), row.url(),
                DateTimeFormatter.ISO_INSTANT.format(row.createdAt()), row.clickCount());
    }

    @DeleteMapping("/{code}")
    public ResponseEntity<Void> delete(@RequestAttribute(ApiKeyFilter.CLIENT_ATTRIBUTE) UUID clientId,
                                       @PathVariable String code) {
        links.delete(clientId, code);
        return ResponseEntity.noContent().build();
    }

    private String shortUrl(String code) {
        return props.publicBaseUrl() + "/" + code;
    }
}
