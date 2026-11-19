package com.hieu.edurepo;

import com.hieu.edurepo.dto.DocumentForm;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.entity.Role;
import com.hieu.edurepo.entity.User;
import com.hieu.edurepo.enums.DocumentStatus;
import com.hieu.edurepo.enums.EducationLevel;
import com.hieu.edurepo.enums.LearningResourceType;
import com.hieu.edurepo.enums.LicenseType;
import com.hieu.edurepo.enums.RoleName;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.repository.RoleRepository;
import com.hieu.edurepo.repository.UserRepository;
import com.hieu.edurepo.service.DocumentService;
import com.hieu.edurepo.service.FileStorageService;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Transactional
class DocumentMetadataIntegrationTest {

    @Autowired DocumentService dichVuTaiLieu;
    @Autowired FileStorageService khoTep;
    @Autowired DocumentRepository khoTaiLieu;
    @Autowired UserRepository khoNguoiDung;
    @Autowired RoleRepository khoVaiTro;
    @Autowired EntityManager quanLyThucThe;
    @Autowired Validator boKiemTra;

    @Test
    void luuDocVaLocMetadataQuaCoSoDuLieu() {
        Role vaiTro = khoVaiTro.findByName(RoleName.SUBMITTER).orElseThrow();
        User tacGia = new User();
        tacGia.setUsername("metadata-test@example.test");
        tacGia.setEmail("metadata-test@example.test");
        tacGia.setFullName("Tác giả metadata");
        tacGia.setPassword("test-password");
        tacGia.setRoles(Set.of(vaiTro));
        tacGia = khoNguoiDung.saveAndFlush(tacGia);

        Document taiLieu = new Document();
        taiLieu.setTitle("Giáo trình metadata");
        taiLieu.setDescription("Nội dung Java");
        taiLieu.setAuthorName("Nhóm tác giả");
        taiLieu.setSummary("Tóm tắt học thuật");
        taiLieu.setKeywords(" Java, Spring, java, ,  Spring   Boot , spring ");
        taiLieu.setLanguageCode(" EN ");
        taiLieu.setLearningResourceType(LearningResourceType.TEXTBOOK);
        taiLieu.setEducationLevel(EducationLevel.ALL_LEVELS);
        taiLieu.setLicenseType(LicenseType.CC_BY);
        taiLieu.setFileName("metadata.pdf");
        taiLieu.setFilePath(khoTep.store(new MockMultipartFile(
                "file", "metadata.pdf", "application/pdf", "%PDF-1.7 metadata".getBytes())));
        taiLieu.setFileType("application/pdf");

        Document banNhap = dichVuTaiLieu.saveDraft(taiLieu, tacGia);
        banNhap.setStatus(DocumentStatus.PUBLISHED);
        khoTaiLieu.saveAndFlush(banNhap);
        quanLyThucThe.clear();

        Document daLuu = khoTaiLieu.findById(banNhap.getId()).orElseThrow();
        assertEquals("Nhóm tác giả", daLuu.getAuthorName());
        assertEquals("Tóm tắt học thuật", daLuu.getSummary());
        assertEquals("Java, Spring, Spring Boot", daLuu.getKeywords());
        assertEquals("en", daLuu.getLanguageCode());
        assertEquals(LearningResourceType.TEXTBOOK, daLuu.getLearningResourceType());
        assertEquals(EducationLevel.ALL_LEVELS, daLuu.getEducationLevel());
        assertEquals(LicenseType.CC_BY, daLuu.getLicenseType());

        assertTrue(dichVuTaiLieu.searchPublished("Spring Boot", null, LearningResourceType.TEXTBOOK,
                EducationLevel.ALL_LEVELS, LicenseType.CC_BY, "en", PageRequest.of(0, 10))
                .getContent().stream().anyMatch(muc -> muc.getId().equals(daLuu.getId())));
        assertFalse(dichVuTaiLieu.searchPublished("Spring Boot", null, LearningResourceType.TEXTBOOK,
                EducationLevel.ALL_LEVELS, LicenseType.CC_BY, "vi", PageRequest.of(0, 10))
                .getContent().stream().anyMatch(muc -> muc.getId().equals(daLuu.getId())));
    }

    @Test
    void tuChoiMaNgonNguNgoaiDanhSach() {
        DocumentForm bieuMau = new DocumentForm();
        bieuMau.setLanguageCode("invalid");
        assertTrue(boKiemTra.validate(bieuMau).stream()
                .anyMatch(loi -> loi.getPropertyPath().toString().equals("languageCode")));
        bieuMau.setLanguageCode("other");
        assertFalse(boKiemTra.validate(bieuMau).stream()
                .anyMatch(loi -> loi.getPropertyPath().toString().equals("languageCode")));
    }
}
