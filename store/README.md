# Google Play store graphics

Upload these in **Play Console → Grow → Store presence → Main store listing → Graphics**.

| File | Play Console field | Spec |
|---|---|---|
| `play-icon-512.png` | App icon | 512×512 PNG, under 1 MB |
| `feature-graphic-1024x500.png` | Feature graphic | 1024×500, 24-bit PNG |
| `screenshot-1.png` … `screenshot-7.png` | Phone screenshots (upload in this order) | 1080×1920 (9:16), 24-bit PNG |

1. Player: verse range, repeat each verse, repeat selection
2. Reciter list (10 reciters)
3. Offline downloads
4. Typing a selection, and saved items
5. Android Auto in a real car: surah list and the playing screen (photos, perspective-corrected)
6. Android Auto in a real car: saved items with the reciter, and the juz list
7. Android Auto in a real car: the pages list and the player's extra buttons (previous/next)

The car photos are in `src/shots/car_*.jpg`. They are cropped to the app's own panel, so the car's controls and the map (street names) are left out.

Tablet screenshots are optional. Skip them unless you want the app featured on tablets.

## Editing and re-rendering

The sources are in `src/` (HTML/SVG with the Tajawal and Amiri fonts from Google Fonts). Phone screen captures are in `src/shots/`.

```powershell
.\store\render.ps1 store\src\icon.svg store\play-icon-512.png 512 512
```

```powershell
.\store\render.ps1 store\src\feature.html store\feature-graphic-1024x500.png 1024 500
```

```powershell
1..7 | % { .\store\render.ps1 store\src\screenshot.html "store\screenshot-$_.png" 1080 1920 "?n=$_" }
```

Chrome saves PNGs with transparency, so convert the feature graphic and screenshots to 24-bit before uploading (Play rejects transparent ones). Re-run the conversion step, or open and re-save them in any image editor.

The app's own launcher icon uses the same artwork: `app/src/main/res/drawable/ic_launcher_foreground.xml` and `ic_launcher_background.xml`, plus a monochrome layer for Android 13+ themed icons.
