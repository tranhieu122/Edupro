package com.hieu.edurepo.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.FlashMap;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.support.SessionFlashMapManager;

/** One-request toast payloads for PRG and Spring Security redirect handlers. */
public final class ToastFlash {
    private ToastFlash() {}

    public static void add(RedirectAttributes redirect, String type, String title, String message) {
        redirect.addFlashAttribute("toastType", type);
        redirect.addFlashAttribute("toastTitle", title);
        redirect.addFlashAttribute("toastMessage", message);
    }

    public static void save(HttpServletRequest request, HttpServletResponse response, String targetPath,
                            String type, String title, String message) {
        FlashMap flash = new FlashMap();
        flash.setTargetRequestPath(targetPath);
        flash.put("toastType", type);
        flash.put("toastTitle", title);
        flash.put("toastMessage", message);
        new SessionFlashMapManager().saveOutputFlashMap(flash, request, response);
    }
}
