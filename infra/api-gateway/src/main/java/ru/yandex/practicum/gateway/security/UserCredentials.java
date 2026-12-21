package ru.yandex.practicum.gateway.security;

import lombok.Data;

import java.util.List;

@Data
public class UserCredentials {
    private String username;
    private String password;
    private List<String> roles;
}