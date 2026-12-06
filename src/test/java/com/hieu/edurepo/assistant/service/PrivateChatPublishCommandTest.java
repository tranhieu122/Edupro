package com.hieu.edurepo.assistant.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PrivateChatPublishCommandTest {

    @Test
    void recognizesNaturalVietnamesePublishCommands() {
        assertThat(PrivateChatService.isPublishCommand("Đăng tải tài liệu giúp tôi")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Đăng tải tài liệu giúp tôi.")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Đăng tài liệu giúp mình")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Đăng tải giúp tôi")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Đăng lên giúp tôi")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Tự động đăng tải tài liệu này")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Upload file này lên kho giúp tôi")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Xuất bản tài liệu này")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Công khai tệp này lên hệ thống")).isTrue();
        assertThat(PrivateChatService.isPublishCommand("Hãy đăng tài liệu này lên EduRepo")).isTrue();
    }

    @Test
    void doesNotMisclassifyQuestionsOrSummariesAsPublishCommands() {
        assertThat(PrivateChatService.isPublishCommand("Tài liệu này đã đăng tải chưa?")).isFalse();
        assertThat(PrivateChatService.isPublishCommand("Tài liệu này đã đăng tải chưa")).isFalse();
        assertThat(PrivateChatService.isPublishCommand("Làm sao để đăng tải tài liệu?")).isFalse();
        assertThat(PrivateChatService.isPublishCommand("Hướng dẫn đăng tải tài liệu")).isFalse();
        assertThat(PrivateChatService.isPublishCommand("Tóm tắt tài liệu này giúp tôi")).isFalse();
        assertThat(PrivateChatService.isPublishCommand("Laravel là gì?")).isFalse();
    }
}
