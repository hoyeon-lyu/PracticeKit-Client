# 1.9 영상 연구 (국내·해외 최신 PvP 영상 각 100편)

- `collect.sh`: 검색어마다 YouTube 결과 페이지(업로드 날짜순, 동영상만: `sp=CAISAhAB`)에서 yt-dlp로 목록 수집
- `select.py`: 쇼츠·1분 미만 제외, 제목·채널 언어로 해외/국내 구분, 최신순 각 100편 → `pick_en.tsv`, `pick_ko.tsv`
- `run_batch.sh`, `chunk.sh`: 영상마다 전투 구간을 받아 `analyze.py`로 측정하고 바로 삭제(한 번에 약 20편씩 나눠 실행)
- `analyze.py`: 화면 가운데 위상 상관으로 가로(요)·세로(피치) 회전 속도, 플릭, 방향 전환 측정 (1.6 측정에 세로 회전 추가)
- `results_all.jsonl`: 측정 결과(영상 200편; 재시도 줄 포함, 영상 id마다 마지막 줄이 최종)

요약은 `practicekit-mod/README.md`의 "1.9 영상 측정"에 있습니다.
