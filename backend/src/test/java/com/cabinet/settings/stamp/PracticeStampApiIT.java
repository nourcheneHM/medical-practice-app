package com.cabinet.settings.stamp;

import static com.cabinet.support.StampImages.jpeg;
import static com.cabinet.support.StampImages.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.BillingTestSupport;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

/** OBS-30 stamp API: ADMIN only (D9), audited, one active version, transaction-safe replacement (safeguard 1). */
class PracticeStampApiIT extends BillingTestSupport {

    private static final String URL = "/api/v1/settings/stamp";

    @AfterEach
    void noActiveStampLeft() {
        UUID adminId = jdbc.queryForObject("SELECT id FROM users WHERE role = 'ADMIN' ORDER BY created_at LIMIT 1", UUID.class);
        jdbc.update("UPDATE practice_stamp SET retired_at = greatest(now(), uploaded_at), retired_by = ? WHERE retired_at IS NULL",
                adminId);
    }

    private ResultActions upload(String bearer, byte[] bytes, String name, String type) throws Exception {
        MockMultipartHttpServletRequestBuilder put = multipart(HttpMethod.PUT, URL).file(new MockMultipartFile("file", name, type, bytes));
        if (bearer != null) {
            put.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mvc.perform(put);
    }

    private UUID uploadOk(byte[] bytes) throws Exception {
        MvcResult r = upload(admin, bytes, "cachet.png", "image/png").andExpect(status().isCreated()).andReturn();
        return UUID.fromString(com.jayway.jsonpath.JsonPath.read(r.getResponse().getContentAsString(), "$.id"));
    }

    private int auditRows(String action, UUID target) {
        return count("SELECT count(*) FROM audit_log WHERE action = ? AND target_type = 'PRACTICE_STAMP' AND target_id = ?",
                action, target);
    }

    private int activeCount() {
        return count("SELECT count(*) FROM practice_stamp WHERE retired_at IS NULL");
    }

    @Test
    void onlyTheAdministratorCanReachTheStamp() throws Exception {
        uploadOk(png(200, 100, false));
        List<String> others = List.of(bearer(doctor()), secretary, bearer(activeUser(Role.PATIENT)));
        for (String token : others) {
            mvc.perform(authed(get(URL), token)).andExpect(status().isForbidden());
            mvc.perform(authed(get(URL + "/image"), token)).andExpect(status().isForbidden());
            upload(token, png(200, 100, false), "c.png", "image/png").andExpect(status().isForbidden());
            mvc.perform(authed(delete(URL), token)).andExpect(status().isForbidden());
        }
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL + "/image")).andExpect(status().isUnauthorized());
        upload(null, png(200, 100, false), "c.png", "image/png").andExpect(status().isUnauthorized());
        mvc.perform(delete(URL)).andExpect(status().isUnauthorized());
        assertThat(activeCount()).isEqualTo(1);
    }

    @Test
    void uploadPreviewAndAudit() throws Exception {
        mvc.perform(authed(get(URL), admin)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STAMP_NOT_SET"));
        UUID id = uploadOk(jpeg(300, 150));
        mvc.perform(authed(get(URL), admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.widthPx").value(300)).andExpect(jsonPath("$.heightPx").value(150));
        MvcResult image = mvc.perform(authed(get(URL + "/image"), admin)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "image/png"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store")).andReturn();
        byte[] png = image.getResponse().getContentAsByteArray();
        assertThat(ImageIO.read(new ByteArrayInputStream(png)).getWidth()).isEqualTo(300);   // the JPEG is stored as PNG
        assertThat(auditRows("CREATE", id)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_log a JOIN practice_stamp s ON s.id = a.target_id WHERE a.target_id = ?"
                + " AND a.patient_id IS NULL", id)).isEqualTo(1);
    }

    @Test
    void replacingRetiresThePreviousVersionWhichIsKept() throws Exception {
        UUID first = uploadOk(png(200, 100, false));
        UUID second = uploadOk(png(250, 120, true));
        assertThat(activeCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT id FROM practice_stamp WHERE retired_at IS NULL", UUID.class)).isEqualTo(second);
        assertThat(count("SELECT count(*) FROM practice_stamp WHERE id = ? AND retired_at IS NOT NULL", first)).isEqualTo(1);
        assertThat(auditRows("REVOKE", first)).isEqualTo(1);
        assertThat(auditRows("CREATE", second)).isEqualTo(1);
    }

    @Test
    void retiringLeavesNoActiveStamp() throws Exception {
        UUID id = uploadOk(png(200, 100, false));
        mvc.perform(authed(delete(URL), admin)).andExpect(status().isNoContent());
        assertThat(activeCount()).isZero();
        assertThat(auditRows("REVOKE", id)).isEqualTo(1);
        mvc.perform(authed(delete(URL), admin)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("STAMP_NOT_SET"));
        mvc.perform(authed(get(URL + "/image"), admin)).andExpect(status().isNotFound());
    }

    @Test
    void invalidFilesAreRefusedAndNothingIsStored() throws Exception {
        int before = count("SELECT count(*) FROM practice_stamp");
        upload(admin, "<svg xmlns='http://www.w3.org/2000/svg'/>".getBytes(StandardCharsets.UTF_8), "cachet.png", "image/png")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("STAMP_FILE_INVALID"))
                .andExpect(jsonPath("$.reason").value("TYPE"));
        upload(admin, png(30, 30, false), "c.png", "image/png").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.reason").value("DIMENSIONS"));
        upload(admin, new byte[StampImageValidator.MAX_BYTES + 10], "c.png", "image/png")
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("STAMP_FILE_TOO_LARGE"));
        assertThat(count("SELECT count(*) FROM practice_stamp")).isEqualTo(before);
    }

    @Test
    void simultaneousUploadsAreSerialisedAndLeaveOneActiveStamp() throws Exception {
        int before = count("SELECT count(*) FROM practice_stamp");
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                byte[] bytes = png(200 + i * 10, 100, false);
                Callable<Integer> call = () -> {
                    start.await();
                    return upload(admin, bytes, "c.png", "image/png").andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            for (Future<Integer> f : results) {
                assertThat(f.get()).isEqualTo(201);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(activeCount()).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM practice_stamp")).isEqualTo(before + 4);
    }
}
