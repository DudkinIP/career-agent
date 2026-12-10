param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [Guid]$ProfileId = [Guid]::Empty
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new()

function Invoke-CareerApi {
    param([string]$Method, [string]$Path, $Body = $null)
    $requestArguments = @{
        Method = $Method
        Uri = "$BaseUrl$Path"
        TimeoutSec = 1200
    }
    if ($null -ne $Body) {
        $requestArguments.ContentType = 'application/json; charset=utf-8'
        $requestArguments.Body = [System.Text.Encoding]::UTF8.GetBytes(($Body | ConvertTo-Json -Depth 20))
    }
    Invoke-RestMethod @requestArguments
}

function Show-Profile {
    param($State)
    Write-Host "`nЦель: $($State.profile.goal)"
    Write-Host "Опыт: $($State.profile.experience)"
    Write-Host "Навыки: $($State.profile.skills -join ', ')"
    Write-Host "Обязательные условия: $($State.profile.hardRequirements -join '; ')"
    Write-Host "Предпочтения: $($State.profile.preferences -join '; ')"
    Write-Host "Подтверждён: $($State.confirmed)"
}

function Start-VacancySearch {
    param([Guid]$Id)
    Write-Host 'Ищу и читаю вакансии. Это может занять несколько минут...'
    $report = Invoke-CareerApi 'POST' "/api/profiles/$Id/searches"
    Write-Host "Результат поиска: $($report.status). Проверено страниц: $($report.evaluated)."
    foreach ($item in $report.recommendations) {
        Write-Host "`n$($item.analysis.title) — $($item.analysis.employer)"
        Write-Host "Оценка соответствия: $($item.analysis.score)/100; статус вакансии: $($item.analysis.availability)"
        Write-Host $item.url
        if ($item.analysis.summary) { Write-Host "  Выжимка: $($item.analysis.summary)" }
        foreach ($reason in $item.analysis.reasons) { Write-Host "  Подходит: $($reason.explanation)" }
        foreach ($gap in $item.analysis.gaps) { Write-Host "  Несовпадение: $($gap.explanation)" }
        foreach ($unknown in $item.analysis.unknowns) { Write-Host "  Уточнить: $unknown" }
        if ($item.analysis.contact) {
            Write-Host "  Контакт из вакансии: $($item.analysis.contact)"
        } else {
            Write-Host '  Связь: откройте карточку вакансии по ссылке выше.'
        }
        if ($item.analysis.messageDraft) {
            Write-Host "`nЧерновик сообщения`n$($item.analysis.messageDraft)"
        }
    }
    if (@($report.recommendations).Count -eq 0) {
        Write-Host 'В этой попытке рекомендации не сформированы.'
    }
    foreach ($issue in $report.issues) { Write-Host "Не удалось завершить часть поиска: $($issue.message)" }
    Write-Host "Отчёт: $($report.id)"
}

if ($ProfileId -eq [Guid]::Empty) {
    $state = Invoke-CareerApi 'POST' '/api/profiles'
    $ProfileId = [Guid]$state.id
} else {
    $state = Invoke-CareerApi 'GET' "/api/profiles/$ProfileId"
}

Write-Host "Профиль: $ProfileId (сохрани ID для продолжения диалога)."
Write-Host 'Расскажи, какую работу ищешь, или вставь текст резюме одним сообщением.'
Write-Host '/resume <путь-к-pdf> — извлечь черновик профиля из PDF; /profile — показать профиль; /confirm — подтвердить и начать поиск; /search — повторить поиск; /exit — выйти.'
Show-Profile $state

while ($true) {
    $message = Read-Host "`nТы"
    if ($message -eq '/exit') { break }
    if ([string]::IsNullOrWhiteSpace($message)) { continue }
    try {
        $state = Invoke-CareerApi 'GET' "/api/profiles/$ProfileId"
        if ($message -match '^/resume\s+(.+)$') {
            $resumePath = $Matches[1].Trim('"')
            if (-not (Test-Path -LiteralPath $resumePath -PathType Leaf)) { throw 'PDF-файл не найден.' }
            $response = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/profiles/$ProfileId/resume" -Form @{ file = Get-Item -LiteralPath $resumePath } -TimeoutSec 1200
            Write-Host "`nАгент: $($response.reply)"
            foreach ($question in $response.questions) { Write-Host $question }
            $state = $response.state
            Show-Profile $state
            continue
        }
        switch ($message) {
            '/profile' { Show-Profile $state }
            '/confirm' {
                $state = Invoke-CareerApi 'POST' "/api/profiles/$ProfileId/confirm" @{ revision = $state.revision }
                Start-VacancySearch $ProfileId
            }
            '/search' { Start-VacancySearch $ProfileId }
            default {
                $reply = Invoke-CareerApi 'POST' "/api/profiles/$ProfileId/messages" @{
                    revision = $state.revision
                    text = $message
                }
                Write-Host "`nАгент: $($reply.reply)"
                foreach ($question in $reply.questions) { Write-Host $question }
                $state = $reply.state
                Show-Profile $state
            }
        }
    } catch {
        $detail = 'Не удалось выполнить запрос. Проверь, что приложение запущено и провайдеры настроены.'
        if ($_.ErrorDetails.Message) {
            try {
                $problem = $_.ErrorDetails.Message | ConvertFrom-Json
                if ($problem.detail) { $detail = $problem.detail }
            } catch {}
        }
        Write-Host $detail
    }
}
