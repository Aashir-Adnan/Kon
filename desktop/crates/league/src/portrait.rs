//! Champion portraits for the phone: the client's own icon (PNG, local asset), shrunk to a few KB. Nothing but id, hash, size
//! and pixels leaves the PC. Same caps as the launcher icons.
use serde_json::{json, Value};

pub const MAX_BYTES: usize = 16 * 1024;
const MAX_PX: u32 = 48;
const MAX_SRC_PX: u32 = 512;
const MAX_SRC_BYTES: usize = 512 * 1024;

#[derive(Clone, Debug, PartialEq)]
pub struct Portrait { pub w: u32, pub h: u32, pub hash: String, pub png: Vec<u8> }

fn fnv(b: &[u8]) -> String {
    format!("{:016x}", b.iter().fold(0xcbf29ce484222325u64, |h, x| (h ^ *x as u64).wrapping_mul(0x100000001b3)))
}

/// Decode the client's PNG, shrink to at most 48 px (then 32), PNG-encode under [`MAX_BYTES`]. None for anything odd.
pub fn shrink(src: &[u8]) -> Option<Portrait> {
    use image::{codecs::png::{CompressionType, FilterType, PngEncoder}, imageops::FilterType as Rs, ImageEncoder};
    if src.is_empty() || src.len() > MAX_SRC_BYTES { return None }
    let img = image::load_from_memory_with_format(src, image::ImageFormat::Png).ok()?.to_rgba8();
    let (w, h) = (img.width(), img.height());
    if w == 0 || h == 0 || w > MAX_SRC_PX || h > MAX_SRC_PX { return None }
    for px in [MAX_PX, 32] {
        let small = image::imageops::resize(&img, (w * px / w.max(h)).max(1), (h * px / w.max(h)).max(1), Rs::Lanczos3);
        let mut png = vec![];
        PngEncoder::new_with_quality(&mut png, CompressionType::Best, FilterType::Adaptive).write_image(small.as_raw(), small.width(), small.height(), image::ExtendedColorType::Rgba8).ok()?;
        if png.len() <= MAX_BYTES { return Some(Portrait { w: small.width(), h: small.height(), hash: fnv(&png), png }) }
    }
    None
}

impl Portrait {
    pub fn message(&self, id: i64) -> Value {
        use base64::Engine as _;
        json!({"type":"portrait","id":id,"hash":self.hash,"w":self.w,"h":self.h,"png":base64::engine::general_purpose::STANDARD.encode(&self.png)})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn png(w: u32, h: u32) -> Vec<u8> {
        use image::{codecs::png::PngEncoder, ImageEncoder};
        let px: Vec<u8> = (0..w * h * 4).map(|i| (i * 7 % 251) as u8).collect();
        let mut out = vec![];
        PngEncoder::new(&mut out).write_image(&px, w, h, image::ExtendedColorType::Rgba8).unwrap();
        out
    }

    #[test]
    fn shrinks_a_120px_icon_under_the_cap_and_rejects_junk() {
        let p = shrink(&png(120, 120)).unwrap();
        assert!(p.png.len() <= MAX_BYTES && p.w <= 48 && p.h <= 48);
        assert_eq!(p.hash.len(), 16);
        assert_eq!(p.message(103)["id"], 103);
        assert!(shrink(b"not a png").is_none());
        assert!(shrink(&png(1000, 10)).is_none()); // beyond the source cap
    }
}
