# study21 (PracticeKit 1.14): Discord PvP community clips

Media channels of the five Minecraft PvP communities in the user's Discord, 20 clips each (Discord search
`has:video in:<media channel>`; KRTiers: whole server). Downloaded with curl (attachments) and yt-dlp (TikTok);
YouTube links could not be fetched from the cloud (bot check) and Medal links had expired.
Kr Spear Mace had only three video posts in the whole server, none downloadable.

1. `dl.py <list> <dir> 20` - download (files named by URL hash; duplicates across servers removed by content hash)
2. `prep.sh` - 640x360, fps capped at 60
3. `runall.sh` -> `analyze21.py` (analyze20.py of study20 + yaw run / calm share, minimum gameplay 5 s)
4. `agg21.py` -> `study21.json` (gameplay-time weighted medians per community; static/spectating clips dropped)
5. `blend21.py study21.json KitProfile.java` - 35% blend of camera/hand numbers + strafe run / calm share

`list_*.json` are the clip URLs with the signed query strings removed (Discord attachment links expire).
