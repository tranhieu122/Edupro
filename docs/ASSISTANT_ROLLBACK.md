# Bản sao trước khi thêm Gemini

Mỗi dòng ánh xạ chính xác file gốc → bản sao trước sửa. `DocumentServiceImpl.java` được sao lưu dự phòng nhưng không sửa trong phần chatbot này.

| File gốc | Bản sao |
| --- | --- |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/pom.xml` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/pom.xml` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/.env.example` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/.env.example` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/resources/application.properties` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/main/resources/application.properties` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/resources/application-dev.properties` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/main/resources/application-dev.properties` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/test/resources/application.properties` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/test/resources/application.properties` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/config/SecurityConfig.java` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/main/java/com/hieu/edurepo/config/SecurityConfig.java` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/security/AccountSessionFilter.java` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/main/java/com/hieu/edurepo/security/AccountSessionFilter.java` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/impl/ReviewServiceImpl.java` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/main/java/com/hieu/edurepo/service/impl/ReviewServiceImpl.java` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/java/com/hieu/edurepo/service/impl/DocumentServiceImpl.java` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/main/java/com/hieu/edurepo/service/impl/DocumentServiceImpl.java` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/resources/templates/fragments/header.html` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/main/resources/templates/fragments/header.html` |
| `C:/Users/thesh/Downloads/BLTcongngheJAVA/EduRepo/src/main/resources/templates/public/document-detail.html` | `C:/Users/thesh/AppData/Local/Temp/EduRepo-before-gemini-20261110-145111/src/main/resources/templates/public/document-detail.html` |

So sánh từng file với bản sao và working tree mới nhất trước khi chép lại. Không dùng reset/checkout. Các file mới trong package `assistant`, template `assistant`, assistant CSS/JS/tests và tài liệu này không có bản sao trước đó. Không xóa V25 nếu migration đã áp dụng; tắt ASSISTANT_ENABLED trước nếu chỉ cần ngưng tính năng.
