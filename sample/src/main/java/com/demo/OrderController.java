package com.demo;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Incoming services. */
@RestController
public class OrderController {
    @GetMapping("/orders/{id}")
    public Map<String, Object> order(@PathVariable int id) {
        Map<String, Object> order = new LinkedHashMap<>();
        order.put("id", id);
        order.put("customer", "Ayşe Yılmaz");
        order.put("total", 149.90);
        return order;
    }

    @PostMapping("/orders")
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> order) {
        Map<String, Object> saved = new LinkedHashMap<>(order);
        saved.put("id", 42);
        saved.put("status", "CREATED");
        return ResponseEntity.status(201).header("X-Order-Id", "42").body(saved);
    }

    @PostMapping("/login")
    public String login(@RequestParam String user, @RequestParam String password) {
        return "welcome " + user;
    }

    @GetMapping("/missing")
    public ResponseEntity<String> missing() {
        return ResponseEntity.status(404).body("{\"error\":\"not found\"}");
    }
}
