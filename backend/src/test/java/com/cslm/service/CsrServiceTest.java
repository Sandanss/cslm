package com.cslm.service;

import com.cslm.exception.BadRequestException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CsrServiceTest {

    // Generated once with: openssl req -new -newkey rsa:2048 -nodes -keyout test.key
    // -subj "/CN=test.example.com" -out test.csr
    private static final String CSR_PEM = """
            -----BEGIN CERTIFICATE REQUEST-----
            MIICYDCCAUgCAQAwGzEZMBcGA1UEAwwQdGVzdC5leGFtcGxlLmNvbTCCASIwDQYJ
            KoZIhvcNAQEBBQADggEPADCCAQoCggEBANTzzqI3aC5fUynZQjglTm/YqhrA/g+Y
            TKGRVb4+LwzdHmpISnKZySGXgQwGGiFhuMbu9501PEywLUDeqvn2pyYRVLKTOSWP
            jPLQNDy8QwlvxRg9C/jBn9YwJPFGk9sj7+x93ZnbTpejUckLJZxLTUZK9A70A3qA
            rjyL4MfqAN3EZDplk1U0RS2K2WK6bCGZO2AXoKBUPIeDIK4/m5VHUly0Pt86WPHC
            YV1Y6QsyYoddGEHaJq7v75wu/a8Em9zWSBnDaH5qgQT2JsmRtyS+o8tk1pqV9Soe
            SbV1zlIua2GP3UOFe4pde6A4xDVMVDon/UaKjYlIJDJiZUdr+nqHs+ECAwEAAaAA
            MA0GCSqGSIb3DQEBCwUAA4IBAQC3nviXCA/dViI8xoEhKz8KaOcrGiot9c07OorN
            6Bt9JZ6WDsAM13C6ZWXr/5ewK6n7IMK18FdENAyafU9/w07AsFrASnNUqL6b8O3E
            UvTTQK8cvYJqEB39ylOn0/cFeLZu7kG4xSUMhdkZqjBdrfsPlMV0cXrcTWlrz96y
            uytTjSD9aPaJyompa5F/BQV67lvf+SunBuUsXhZ69n98Qt7GcKH+6TtzhKSF/onb
            Rai8JL2VgLM6bU6u9DpNGxFN+4/6c187N+qiGDhrLe2fTsujidYmVKaplm/S1ccE
            eEXP8n2MxBI3UtU1cQAkAk2+3H8LqJ5b3AzdROItoyEXK/qz
            -----END CERTIFICATE REQUEST-----
            """;

    // Self-signed certificate issued from the exact same key pair as CSR_PEM above.
    private static final String MATCHING_CERT_PEM = """
            -----BEGIN CERTIFICATE-----
            MIIDFzCCAf+gAwIBAgIUVwd8KPvwmAxCJm5RswMrj19EbYEwDQYJKoZIhvcNAQEL
            BQAwGzEZMBcGA1UEAwwQdGVzdC5leGFtcGxlLmNvbTAeFw0yNjEyMDUyMTI1NTJa
            Fw0yNzEyMDUyMTI1NTJaMBsxGTAXBgNVBAMMEHRlc3QuZXhhbXBsZS5jb20wggEi
            MA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQDU886iN2guX1Mp2UI4JU5v2Koa
            wP4PmEyhkVW+Pi8M3R5qSEpymckhl4EMBhohYbjG7vedNTxMsC1A3qr59qcmEVSy
            kzklj4zy0DQ8vEMJb8UYPQv4wZ/WMCTxRpPbI+/sfd2Z206Xo1HJCyWcS01GSvQO
            9AN6gK48i+DH6gDdxGQ6ZZNVNEUtitliumwhmTtgF6CgVDyHgyCuP5uVR1JctD7f
            OljxwmFdWOkLMmKHXRhB2iau7++cLv2vBJvc1kgZw2h+aoEE9ibJkbckvqPLZNaa
            lfUqHkm1dc5SLmthj91DhXuKXXugOMQ1TFQ6J/1Gio2JSCQyYmVHa/p6h7PhAgMB
            AAGjUzBRMB0GA1UdDgQWBBQMUXd7CWBGpAZMx6OAw3ERmTnGsTAfBgNVHSMEGDAW
            gBQMUXd7CWBGpAZMx6OAw3ERmTnGsTAPBgNVHRMBAf8EBTADAQH/MA0GCSqGSIb3
            DQEBCwUAA4IBAQDOoRwRg/XIPeRjZja116Mg0+V19WWBdmldB1SWSdZBEAQZ8/jg
            uO7m3D3AEB/Ur11f2H4e88OtNiKBrQyOUUiCtszC235j4v8AfYdkJrAwXooX0GGc
            F6rZDSOpnTcMlOXTVkvYw9c3RshBJlfjPHTi9TslvwhIzK3YfwPmnLgpCzgShEpG
            WnNgiumEBcuUbj536uREBmLmNeT7Q/R68zIEwKWNn6I9yfwZn/baqaB/5NSzoSMG
            sq1NfMbA5QzBLEWpsPNQRf3R82OTiXeFwrlmdvcXxGrkP5RHl+K6HeoaPi+166p3
            rhcBuCMX/5Ro8m7tGx9ehKLa96zZ+OOGOWGs
            -----END CERTIFICATE-----
            """;

    // Unrelated certificate, different key pair entirely.
    private static final String OTHER_CERT_PEM = """
            -----BEGIN CERTIFICATE-----
            MIIDGTCCAgGgAwIBAgIUWOpv7/UYrwXrWSPtivhMhVqljTIwDQYJKoZIhvcNAQEL
            BQAwHDEaMBgGA1UEAwwRb3RoZXIuZXhhbXBsZS5jb20wHhcNMjYxMjA1MjEyNTUy
            WhcNMjcxMjA1MjEyNTUyWjAcMRowGAYDVQQDDBFvdGhlci5leGFtcGxlLmNvbTCC
            ASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAKFBuiwH0q74UZX13vRxpTvu
            Pvd8jcjl5YEjcZrNlgaqorSp93O8H+nQqQHOg7QjpBN7lqa1q3WbwXpxX3ia4ka2
            pN9lONPG0zMULk9m3IAQ64UDFik8Ed/nerOWN3fy2b9X2EBftFebWMMZ65ZV6AHk
            QlXEtakRbPa7d+Vnb6+REQ4zwxcam39+C8hbyzb5xf3g5yf+UchwIWClvqVSE3AV
            RFO7AXJg+wRKIzT2N0OxwX4l252f+xWfyO1ojefg2R2ickpWOUrU8QrQD1RJEV07
            W+4CoKBq0JWUGqUsgN59z8ieaKj5ooIBA77xcZtSetwJuPfIlAP9/oQ6n3Z6c7EC
            AwEAAaNTMFEwHQYDVR0OBBYEFM/hVaGyPEGyaHzQiW2k6E5kyfAaMB8GA1UdIwQY
            MBaAFM/hVaGyPEGyaHzQiW2k6E5kyfAaMA8GA1UdEwEB/wQFMAMBAf8wDQYJKoZI
            hvcNAQELBQADggEBAIUjTmVhqU4N8mFExYv31T61g7D+OJgHSdR/GKezAcvrUSkb
            szNJrvx+rONAlU3vTKhP1iWrSclbhMFmZfwf8O88xMfOCEOrBn2NvuTN5UmHUkFk
            96Ch+mdlAfFQAibsRhFIJJbwEpxrzUkC8TYfK4OODBNHy+ozW6mMj58PsaKFa/C6
            Oie8CZenXJM0nNJICVdcFKhN5tG5eKLAB+cJdeVnSpIxQdfM3mktlKHJFxR8Ri0T
            ddkRGKg72poEGmtcxT2TxEzojggtunumoJRdKb7TPvZ43VbqowX3t2iGv9AbbXTI
            TKAa9qvGAqjhBCSI66OlJlCGbX1Vxjuz7VDYLUs=
            -----END CERTIFICATE-----
            """;

    private final CsrService service = new CsrService();

    @Test
    void extractSubjectPublicKeyInfoReadsAValidCsr() {
        byte[] spki = service.extractSubjectPublicKeyInfo(CSR_PEM);

        assertThat(spki).isNotEmpty();
    }

    @Test
    void extractSubjectPublicKeyInfoRejectsGarbage() {
        assertThatThrownBy(() -> service.extractSubjectPublicKeyInfo("not a csr"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void extractSubjectPublicKeyInfoRejectsAWellFormedPemOfTheWrongType() {
        assertThatThrownBy(() -> service.extractSubjectPublicKeyInfo(MATCHING_CERT_PEM))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("PKCS#10");
    }

    @Test
    void matchesPublicKeyIsTrueForTheCertificateIssuedFromThatExactCsr() throws Exception {
        assertThat(service.matchesPublicKey(CSR_PEM, parseCertificate(MATCHING_CERT_PEM).getPublicKey())).isTrue();
    }

    @Test
    void matchesPublicKeyIsFalseForAnUnrelatedCertificate() throws Exception {
        assertThat(service.matchesPublicKey(CSR_PEM, parseCertificate(OTHER_CERT_PEM).getPublicKey())).isFalse();
    }

    private X509Certificate parseCertificate(String pem) throws Exception {
        CertificateFactory factory = CertificateFactory.getInstance("X.509");
        return (X509Certificate) factory.generateCertificate(
                new ByteArrayInputStream(pem.getBytes(StandardCharsets.UTF_8)));
    }
}
