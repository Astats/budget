package com.astats.budget.shared.web;

import com.astats.api.MetaApi;
import com.astats.api.model.Info;
import java.util.Objects;
import org.springframework.boot.info.BuildProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/v1/info}: versions of the API contract and of the running build (public). */
@RestController
class InfoController implements MetaApi {

    private final BuildProperties build;

    InfoController(BuildProperties build) {
        this.build = build;
    }

    @Override
    public ResponseEntity<Info> getInfo() {
        // Written by the Gradle `bootBuildInfo` task; `apiVersion` is the contract's info.version.
        return ResponseEntity.ok(new Info()
                .apiVersion(Objects.requireNonNull(build.get("apiVersion"), "build-info apiVersion"))
                .buildVersion(Objects.requireNonNull(build.getVersion(), "build-info version")));
    }
}
