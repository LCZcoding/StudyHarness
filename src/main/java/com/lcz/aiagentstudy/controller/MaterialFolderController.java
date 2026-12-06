package com.lcz.aiagentstudy.controller;

import com.lcz.aiagentstudy.exception.BadRequestException;
import com.lcz.aiagentstudy.repository.MaterialFolderRepository;
import com.lcz.aiagentstudy.repository.MaterialFolderRepository.Folder;
import com.lcz.aiagentstudy.web.CurrentUserResolver;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/material-folders")
@RequiredArgsConstructor
public class MaterialFolderController {
    private final CurrentUserResolver currentUserResolver;
    private final MaterialFolderRepository folders;

    public record FolderName(@NotBlank(message = "请输入文件夹名称")
                             @Size(max = 100, message = "文件夹名称最多 100 字") String name) {
    }

    @GetMapping
    public List<Folder> list(HttpServletRequest request) {
        return folders.list(currentUserResolver.requireUserId(request));
    }

    @PostMapping
    public ResponseEntity<Folder> create(@Valid @RequestBody FolderName body, HttpServletRequest request) {
        Folder folder = folders.create(currentUserResolver.requireUserId(request), folderName(body));
        return ResponseEntity.created(URI.create("/material-folders/" + folder.id())).body(folder);
    }

    @PatchMapping("/{id}")
    public Folder rename(@PathVariable UUID id, @Valid @RequestBody FolderName body, HttpServletRequest request) {
        return folders.rename(currentUserResolver.requireUserId(request), id, folderName(body));
    }

    private static String folderName(FolderName body) {
        String name = body.name().strip();
        if (name.codePoints().anyMatch(Character::isISOControl)) {
            throw new BadRequestException("文件夹名称不能包含控制字符");
        }
        return name;
    }
}
