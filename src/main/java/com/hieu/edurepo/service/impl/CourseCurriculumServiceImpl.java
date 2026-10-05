package com.hieu.edurepo.service.impl;

import com.hieu.edurepo.dto.CourseLessonForm;
import com.hieu.edurepo.dto.CourseModuleForm;
import com.hieu.edurepo.entity.Course;
import com.hieu.edurepo.entity.CourseLesson;
import com.hieu.edurepo.entity.CourseModule;
import com.hieu.edurepo.entity.Document;
import com.hieu.edurepo.exception.ResourceNotFoundException;
import com.hieu.edurepo.repository.CourseLessonRepository;
import com.hieu.edurepo.repository.CourseModuleRepository;
import com.hieu.edurepo.repository.CourseRepository;
import com.hieu.edurepo.repository.DocumentRepository;
import com.hieu.edurepo.service.CourseCurriculumService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@Transactional
public class CourseCurriculumServiceImpl implements CourseCurriculumService {

    private final CourseRepository courseRepository;
    private final CourseModuleRepository moduleRepository;
    private final CourseLessonRepository lessonRepository;
    private final DocumentRepository documentRepository;

    public CourseCurriculumServiceImpl(CourseRepository courseRepository,
                                       CourseModuleRepository moduleRepository,
                                       CourseLessonRepository lessonRepository,
                                       DocumentRepository documentRepository) {
        this.courseRepository = courseRepository;
        this.moduleRepository = moduleRepository;
        this.lessonRepository = lessonRepository;
        this.documentRepository = documentRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CourseModule> getModulesByCourseId(Long courseId) {
        List<CourseModule> modules = moduleRepository.findByCourseIdOrderByDisplayOrderAsc(courseId);
        for (CourseModule mod : modules) {
            if (mod.getLessons() != null) {
                mod.getLessons().size();
                for (CourseLesson l : mod.getLessons()) {
                    if (l.getDocument() != null) {
                        l.getDocument().getTitle();
                        l.getDocument().getFileName();
                    }
                }
            }
        }
        return modules;
    }

    @Override
    @Transactional(readOnly = true)
    public CourseModule getModuleById(Long moduleId) {
        return moduleRepository.findById(moduleId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy module ID: " + moduleId));
    }

    @Override
    public CourseModule addModule(Long courseId, CourseModuleForm form) {
        Course course = courseRepository.findById(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy khóa học ID: " + courseId));

        CourseModule module = new CourseModule();
        module.setCourse(course);
        module.setTitle(form.getTitle().trim());
        module.setDescription(form.getDescription());
        module.setEstimatedDurationMinutes(form.getEstimatedDurationMinutes());

        int order = form.getDisplayOrder();
        if (order <= 0) {
            order = (int) moduleRepository.countByCourseId(courseId) + 1;
        }
        module.setDisplayOrder(order);

        return moduleRepository.save(module);
    }

    @Override
    public CourseModule updateModule(Long moduleId, CourseModuleForm form) {
        CourseModule module = getModuleById(moduleId);
        module.setTitle(form.getTitle().trim());
        module.setDescription(form.getDescription());
        module.setEstimatedDurationMinutes(form.getEstimatedDurationMinutes());
        if (form.getDisplayOrder() > 0) {
            module.setDisplayOrder(form.getDisplayOrder());
        }
        return moduleRepository.save(module);
    }

    @Override
    public void deleteModule(Long moduleId) {
        CourseModule module = getModuleById(moduleId);
        Long courseId = module.getCourse().getId();
        moduleRepository.delete(module);
        moduleRepository.flush();

        List<CourseModule> remaining = moduleRepository.findByCourseIdOrderByDisplayOrderAsc(courseId);
        for (int i = 0; i < remaining.size(); i++) {
            remaining.get(i).setDisplayOrder(i + 1);
        }
        moduleRepository.saveAll(remaining);
    }

    @Override
    public void moveModule(Long moduleId, boolean up) {
        CourseModule current = getModuleById(moduleId);
        List<CourseModule> modules = moduleRepository.findByCourseIdOrderByDisplayOrderAsc(current.getCourse().getId());
        int index = -1;
        for (int i = 0; i < modules.size(); i++) {
            if (modules.get(i).getId().equals(moduleId)) {
                index = i;
                break;
            }
        }
        if (index == -1) return;

        int targetIndex = up ? index - 1 : index + 1;
        if (targetIndex >= 0 && targetIndex < modules.size()) {
            CourseModule target = modules.get(targetIndex);
            int temp = current.getDisplayOrder();
            current.setDisplayOrder(target.getDisplayOrder());
            target.setDisplayOrder(temp);
            moduleRepository.save(current);
            moduleRepository.save(target);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<CourseLesson> getLessonsByModuleId(Long moduleId) {
        return lessonRepository.findByModuleIdOrderByDisplayOrderAsc(moduleId);
    }

    @Override
    @Transactional(readOnly = true)
    public CourseLesson getLessonById(Long lessonId) {
        CourseLesson lesson = lessonRepository.findById(lessonId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy bài học ID: " + lessonId));
        if (lesson.getDocument() != null) {
            lesson.getDocument().getTitle();
            lesson.getDocument().getFileName();
        }
        if (lesson.getModule() != null) {
            lesson.getModule().getTitle();
            if (lesson.getModule().getCourse() != null) {
                lesson.getModule().getCourse().getTitle();
            }
        }
        return lesson;
    }

    @Override
    public CourseLesson addLesson(Long moduleId, CourseLessonForm form) {
        CourseModule module = getModuleById(moduleId);
        CourseLesson lesson = new CourseLesson();
        lesson.setModule(module);
        lesson.setTitle(form.getTitle().trim());
        lesson.setDescription(form.getDescription());
        lesson.setLessonType(form.getLessonType());
        lesson.setVideoUrl(form.getVideoUrl());
        lesson.setContent(form.getContent());
        lesson.setDurationMinutes(form.getDurationMinutes());
        lesson.setPreviewAllowed(form.isPreviewAllowed());

        int order = form.getDisplayOrder();
        if (order <= 0) {
            order = (int) lessonRepository.countByModuleId(moduleId) + 1;
        }
        lesson.setDisplayOrder(order);

        // Link with EduRepo document if provided
        if (form.getDocumentId() != null) {
            Document doc = documentRepository.findById(form.getDocumentId()).orElse(null);
            lesson.setDocument(doc);
        } else {
            lesson.setDocument(null);
        }

        return lessonRepository.save(lesson);
    }

    @Override
    public CourseLesson updateLesson(Long lessonId, CourseLessonForm form) {
        CourseLesson lesson = getLessonById(lessonId);
        lesson.setTitle(form.getTitle().trim());
        lesson.setDescription(form.getDescription());
        lesson.setLessonType(form.getLessonType());
        lesson.setVideoUrl(form.getVideoUrl());
        lesson.setContent(form.getContent());
        lesson.setDurationMinutes(form.getDurationMinutes());
        lesson.setPreviewAllowed(form.isPreviewAllowed());
        if (form.getDisplayOrder() > 0) {
            lesson.setDisplayOrder(form.getDisplayOrder());
        }

        if (form.getDocumentId() != null) {
            Document doc = documentRepository.findById(form.getDocumentId()).orElse(null);
            lesson.setDocument(doc);
        } else {
            lesson.setDocument(null);
        }

        return lessonRepository.save(lesson);
    }

    @Override
    public void deleteLesson(Long lessonId) {
        CourseLesson lesson = getLessonById(lessonId);
        Long moduleId = lesson.getModule().getId();
        lessonRepository.delete(lesson);
        lessonRepository.flush();

        List<CourseLesson> remaining = lessonRepository.findByModuleIdOrderByDisplayOrderAsc(moduleId);
        for (int i = 0; i < remaining.size(); i++) {
            remaining.get(i).setDisplayOrder(i + 1);
        }
        lessonRepository.saveAll(remaining);
    }

    @Override
    public void moveLesson(Long lessonId, boolean up) {
        CourseLesson current = getLessonById(lessonId);
        List<CourseLesson> lessons = lessonRepository.findByModuleIdOrderByDisplayOrderAsc(current.getModule().getId());
        int index = -1;
        for (int i = 0; i < lessons.size(); i++) {
            if (lessons.get(i).getId().equals(lessonId)) {
                index = i;
                break;
            }
        }
        if (index == -1) return;

        int targetIndex = up ? index - 1 : index + 1;
        if (targetIndex >= 0 && targetIndex < lessons.size()) {
            CourseLesson target = lessons.get(targetIndex);
            int temp = current.getDisplayOrder();
            current.setDisplayOrder(target.getDisplayOrder());
            target.setDisplayOrder(temp);
            lessonRepository.save(current);
            lessonRepository.save(target);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public CourseLesson getFirstLesson(Long courseId) {
        return lessonRepository.findFirstByCourseId(courseId).orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public CourseLesson getNextLesson(Long courseId, Long currentLessonId) {
        List<CourseLesson> all = lessonRepository.findAllByCourseIdOrdered(courseId);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).getId().equals(currentLessonId)) {
                if (i + 1 < all.size()) {
                    return all.get(i + 1);
                }
                break;
            }
        }
        return null;
    }

    @Override
    @Transactional(readOnly = true)
    public CourseLesson getPreviousLesson(Long courseId, Long currentLessonId) {
        List<CourseLesson> all = lessonRepository.findAllByCourseIdOrdered(courseId);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).getId().equals(currentLessonId)) {
                if (i - 1 >= 0) {
                    return all.get(i - 1);
                }
                break;
            }
        }
        return null;
    }
}
