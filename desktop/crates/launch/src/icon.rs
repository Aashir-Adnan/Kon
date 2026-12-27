//! App icons for the phone's tiles. The PC extracts the real icon (Windows shell), shrinks it, and sends a small PNG by launcher id.
//! Nothing here ever carries a path or URL to the phone: only id, hash, size and pixels.
use serde_json::{json, Value};

/// Hard caps. One icon is a few KB; a catalog (24 entries) stays far under the 1 MiB frame limit.
pub const MAX_BYTES: usize = 16 * 1024;
pub const MAX_PX: u32 = 64;
pub const MAX_TOTAL: usize = 256 * 1024;
/// Largest source bitmap we accept from a backend (a jumbo shell icon is 256).
const MAX_SRC_PX: u32 = 512;

/// Raw RGBA pixels from a backend.
pub struct Raw { pub w: u32, pub h: u32, pub rgba: Vec<u8> }

#[derive(Clone, Debug, PartialEq)]
pub struct Icon { pub w: u32, pub h: u32, pub hash: String, pub png: Vec<u8> }

impl Icon {
    pub fn message(&self, id: &str) -> Value {
        use base64::Engine as _;
        json!({"type":"icon","id":id,"hash":self.hash,"w":self.w,"h":self.h,"png":base64::engine::general_purpose::STANDARD.encode(&self.png)})
    }
}

/// FNV-1a 64 as 16 hex chars: a cache key for the phone, not a security hash.
pub fn fnv(b: &[u8]) -> String {
    format!("{:016x}", b.iter().fold(0xcbf29ce484222325u64, |h, x| (h ^ *x as u64).wrapping_mul(0x100000001b3)))
}

/// Shrink to at most 64 px (keeping aspect, alpha) and PNG-encode; steps down to 48 then 32 px when over [`MAX_BYTES`].
/// None for a broken bitmap or when even 32 px does not fit. shortcut: no palette quantization, upgrade if icons routinely hit the cap.
pub fn encode(raw: &Raw) -> Option<Icon> {
    use image::{codecs::png::{CompressionType, FilterType, PngEncoder}, imageops::FilterType as Rs, ImageEncoder, RgbaImage};
    if raw.w == 0 || raw.h == 0 || raw.w > MAX_SRC_PX || raw.h > MAX_SRC_PX { return None }
    let src = RgbaImage::from_raw(raw.w, raw.h, raw.rgba.clone())?;
    for px in [MAX_PX, 48, 32] {
        let img = if raw.w.max(raw.h) > px { image::imageops::resize(&src, (raw.w * px / raw.w.max(raw.h)).max(1), (raw.h * px / raw.w.max(raw.h)).max(1), Rs::Lanczos3) } else { src.clone() };
        let mut png = vec![];
        PngEncoder::new_with_quality(&mut png, CompressionType::Best, FilterType::Adaptive).write_image(img.as_raw(), img.width(), img.height(), image::ExtendedColorType::Rgba8).ok()?;
        if png.len() <= MAX_BYTES { return Some(Icon { w: img.width(), h: img.height(), hash: fnv(&png), png }) }
    }
    None
}

/// Read `w`,`h` from a cached PNG (disk cache entries carry no side data).
pub fn from_png(png: Vec<u8>) -> Option<Icon> {
    let (w, h) = image::load_from_memory_with_format(&png, image::ImageFormat::Png).ok().map(|i| (i.width(), i.height()))?;
    (png.len() <= MAX_BYTES && w <= MAX_PX && h <= MAX_PX).then(|| Icon { w, h, hash: fnv(&png), png })
}

/// First REG_SZ value of `reg query` output as an executable path: `"C:\x\a.exe" --arg`, `C:\x\a.exe,0` or `C:\x\a.exe -x`.
#[cfg_attr(not(windows), allow(dead_code))]
pub fn parse_reg_exe(out: &str) -> Option<String> {
    let v = out.lines().find_map(|l| l.trim().split_once("REG_SZ").map(|(_, v)| v.trim().to_string()))?;
    let exe = if let Some(r) = v.strip_prefix('"') { r.split('"').next()?.to_string() } else { let l = v.to_ascii_lowercase(); v[..l.find(".exe")? + 4].to_string() };
    crate::valid_exe_path(&exe).then_some(exe)
}

#[cfg(test)]
mod tests {
    use super::*;
    fn raw(w: u32, h: u32, mut f: impl FnMut(u32, u32) -> [u8; 4]) -> Raw { let mut v = vec![]; for y in 0..h { for x in 0..w { v.extend(f(x, y)) } } Raw { w, h, rgba: v } }
    #[test]
    fn shrinks_and_keeps_alpha() {
        let i = encode(&raw(256, 128, |x, y| [x as u8, y as u8, 90, if x < 8 { 0 } else { 255 }])).unwrap();
        assert_eq!((i.w, i.h), (64, 32));
        assert!(i.png.len() <= MAX_BYTES);
        let back = image::load_from_memory(&i.png).unwrap().to_rgba8();
        assert_eq!(back.get_pixel(0, 0)[3], 0, "transparent corner survives");
        assert_eq!(from_png(i.png.clone()).unwrap(), i);
    }
    #[test]
    fn noise_over_the_cap_steps_down_then_gives_up_never_exceeds() {
        let mut s = 12345u32;
        let noisy = raw(64, 64, |_, _| { s = s.wrapping_mul(1664525).wrapping_add(1013904223); s.to_be_bytes() });
        match encode(&noisy) { Some(i) => assert!(i.png.len() <= MAX_BYTES), None => {} }
        assert!(encode(&raw(0, 0, |_, _| [0; 4])).is_none());
        assert!(encode(&raw(600, 4, |_, _| [0; 4])).is_none());
        assert!(encode(&Raw { w: 4, h: 4, rgba: vec![0; 10] }).is_none());
    }
    #[test]
    fn parses_registry_commands() {
        assert_eq!(parse_reg_exe("\r\nHKEY_CLASSES_ROOT\\discord\\DefaultIcon\r\n    (Default)    REG_SZ    C:\\Users\\a\\Discord\\Discord.exe,0\r\n").as_deref(), Some("C:\\Users\\a\\Discord\\Discord.exe"));
        assert_eq!(parse_reg_exe("    (Default)    REG_SZ    \"C:\\Program Files\\S\\Spotify.exe\" --uri=\"%1\"").as_deref(), Some("C:\\Program Files\\S\\Spotify.exe"));
        assert!(parse_reg_exe("    (Default)    REG_SZ    notabsolute.exe").is_none() && parse_reg_exe("nothing").is_none());
    }
}
