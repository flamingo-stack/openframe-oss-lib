package com.openframe.api.dto.user;

import com.openframe.api.dto.image.ImageDto;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.springframework.util.StringUtils.hasText;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserResponse {
    private String id;
    private String email;
    private boolean emailVerified;
    private String firstName;
    private String lastName;
    private List<String> roles;
    private String status;
    private ImageDto image;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public String nameOrEmail() {
        String name = Stream.of(firstName, lastName)
                .filter(StringUtils::hasText)
                .collect(Collectors.joining(" "));
        return hasText(name) ? name : email;
    }
}


