package com.example.chatbot.landingpage.controller;

import com.example.chatbot.landingpage.service.ChatService;
import org.springframework.web.bind.annotation.*;

@RestController
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping("/chat")
    public String chat(@RequestParam String message) {
        return chatService.chat(message);
    }
}
