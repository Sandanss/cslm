package com.cslm.service;

import com.cslm.exception.BadRequestException;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.pkcs.PKCS10CertificationRequest;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.StringReader;
import java.security.PublicKey;
import java.util.Arrays;

/**
 * Reads a PKCS#10 certificate request (CSR) - the JDK's own java.security.cert has no support
 * for this format, only for X.509 certificates/CRLs, so BouncyCastle is used here. A CSR only
 * ever contains a public key plus a signature proving possession of the matching private key,
 * never the private key itself, so parsing and storing it is safe.
 */
@Service
public class CsrService {

    // Used both to validate a CSR's format when it is first submitted, and later to compare
    // it against the signed certificate uploaded to complete a renewal.
    public byte[] extractSubjectPublicKeyInfo(String csrPem) {
        try (PEMParser parser = new PEMParser(new StringReader(csrPem))) {
            Object parsed = parser.readObject();
            if (!(parsed instanceof PKCS10CertificationRequest csr)) {
                throw new BadRequestException("El contenido no es un CSR (PKCS#10) válido.");
            }
            return csr.getSubjectPublicKeyInfo().getEncoded();
        } catch (IOException e) {
            throw new BadRequestException("No se pudo leer el CSR.");
        }
    }

    public boolean matchesPublicKey(String csrPem, PublicKey certificatePublicKey) {
        return Arrays.equals(extractSubjectPublicKeyInfo(csrPem), certificatePublicKey.getEncoded());
    }
}
