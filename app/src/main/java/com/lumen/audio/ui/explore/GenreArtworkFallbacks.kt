package com.lumen.audio.ui.explore

private val coverSize = Regex("=w\\d+-h\\d+|=s\\d+")

/** The release requests the 480px CDN bucket for the card's 360px decode. */
internal fun String.genreCoverUrl(): String {
    val url = if (startsWith("//")) "https:$this" else this
    if ("googleusercontent.com/" !in url && "ggpht.com/" !in url) return url
    return coverSize.replace(url) { if (it.value.startsWith("=s")) "=s480" else "=w480-h480" }
}

/** YouTube artwork from SpatialFlow 1.8.2. Matching order matters for labels like Indian Pop. */
internal fun fallbackGenreArtwork(title: String): String? {
    val label = title.lowercase()
    return when {
        "chill" in label ->
            "https://yt3.googleusercontent.com/5Wbm5UXl8JWjFxHXdnhhbFPT86rn-7KP0QEprpDUR2orURbk0VXsXWnEJ8drqQKzSdUd-LIJgScxHxF7uw=w120-h120-l90-rj"
        "commute" in label || "travel" in label ->
            "https://yt3.googleusercontent.com/lEJ45zST5h0zYX0ZzFrIPf0OUunLaY7Gz83K93DQMTKCILUkA3Y6kLrrKuaREKZkmwpMlEVwf1eMD2QYKg=w544-h544-l90-rj"
        "energize" in label || "energy" in label ->
            "https://i.ytimg.com/vi/iGvcyYwNV7E/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3lKGLBfK6iCjZPvJVqAl4BvHZpOrg"
        "feel good" in label || "happy" in label || "feelgood" in label ->
            "https://yt3.googleusercontent.com/AT2wfk1PvKjnHO7BzH2i2NkAvqRy_oZNEq48QGBlLJb51AuguCiR3mzp99X1uFdZezAkoSJ2WGjUU-HXZg=w120-h120-l90-rj"
        "focus" in label || "study" in label ->
            "https://yt3.googleusercontent.com/Aen64Gcp92yGdBM6LLWFk8vXDF3l6fzWHnyRJJFmjOcqZovwI9ddtd0ONGGaLUYRiRCswTDhcY8DFM1h=w544-h544-l90-rj"
        "gaming" in label ->
            "https://yt3.googleusercontent.com/oV0yx_UYlchhRaC5R4sKpDQGbEw1ZzxvvDYESz3shjne70pJwFotUmQc7kGayhY7EXIoTrZxsMsUBeE=w120-h120-l90-rj"
        "party" in label ->
            "https://yt3.googleusercontent.com/voQriSjwTDvhYfOsDX3TqTfNOVtVoZyY3TIlDjem4209T6nU839S6NoMERGoN7UisKAFSsViy4Qv6gRI=w544-h544-l90-rj"
        "romance" in label || "love" in label ->
            "https://yt3.googleusercontent.com/kIN6MHu8YyLF7_FOxwoC0LSbZM4zMMiDLvR5dlnjR8d17Bnt_eLsSvCddxrFm47b9gLNpbd0v6tLvHc=w120-h120-l90-rj"
        "sad" in label || "cry" in label ->
            "https://i.ytimg.com/vi/q48Y5Hf83Bk/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3kotH-DjBWGPNSCY-2wJM_ZN3ASdw"
        "sleep" in label || "relax" in label ->
            "https://yt3.googleusercontent.com/Rh31BmBmpm5nP3lM-XO-q-546S1cUAoCSFmqWSSiS01jekVhS7fQqmeFuiK-gYKPDrY9QOHfa9G_2iI-=w120-h120-l90-rj"
        "workout" in label || "gym" in label || "fitness" in label ->
            "https://yt3.googleusercontent.com/6gEZkZYsLbktcQLbZhPzVj4KGD-WI69Y_2TA3D1XglIkivE0VXiN1byza_D8LFhIACBVTf839kflhzGo=w120-h120-l90-rj"

        "african" in label ->
            "https://lh3.googleusercontent.com/_QE_u2AbzzmENeNq9ixrSpB_dZHCgX1sX9_4NAzGIWTR8Gd6jHpGcUZlmG4ZjA97F7pHrErkFOdNfw=w120-h120-p-l90-rj"
        "arabic" in label ->
            "https://i.ytimg.com/vi/y0ua77o3rJI/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3l2sZyORL_jC9GB3-KnnTVOlbAI_w"
        "bengali" in label ->
            "https://yt3.googleusercontent.com/PM75ZJhqaLfpFMqx_rJdOnshUdE5IPfko7RYkIXe__rRZlwxKXfAA5P_Zifqx_uu8V-WBSJSCpInAFpa=w544-h544-l90-rj"
        "bhojpuri" in label ->
            "https://yt3.googleusercontent.com/DL2RONGBWdojmekrXzdYa6o0_uAcJ2F_rJbqBsfgJ2_tyxJDl3z9ItBF5t13PuZc6uIVXcUU-G1hyySY=w120-h120-l90-rj"
        "carnatic" in label ->
            "https://i.ytimg.com/vi/Go-mAJpH6_w/sddefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCghqEJQEGHgg6AJIWg&rs=AMzJL3l9U87DpC3SxCi9IUtuP6XTT0BvZg"
        "gujarati" in label ->
            "https://i.ytimg.com/vi/MRWHOvPSIi4/sddefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCghqEJQEGHgg6AJIWg&rs=AMzJL3kWFdDEPqjyHY4zyTDmn8I-vI4OZA"
        "haryanvi" in label ->
            "https://yt3.googleusercontent.com/9b6smz_a_wDIELlfuNtf8Py4dxQvkYhrY0JTpbiJ1nEBXXigtYMHokGkUySMJfw2We7fJhjz-x_u2MrT=w120-h120-l90-rj"
        "hindi" in label && "hindustani" !in label ->
            "https://lh3.googleusercontent.com/bbR8znm7CX07mCGQH-M484ckFRaKkSmTjwrwuFZxQUBy7Uc5gQcintkpqDXCuSX0DdLLg2aPskZhC2s=w120-h120-p-l90-rj"
        "hindustani" in label ->
            "https://yt3.googleusercontent.com/5tDBQm5emPRocnpNzBKKra2IVSEFAVodBuq6X9tbMc0PVNR9J7YHwKNgvVe1V_mDAsUPRl7F_Az-=s1200"
        "kannada" in label ->
            "https://yt3.googleusercontent.com/zSzuaIP-OMj_kns5Q4erv8rW0-oMS5fIbANYcUt_2cnyKQ_3ThEFP4AvjH_D7DeWlCtRQ60ULA=w120-h120-l90-rj-dcpUWACyIJ"
        "malayalam" in label ->
            "https://yt3.googleusercontent.com/Q3SvVNKE33VIDryHPfRmw8TFI5S7N_cf37OIXSoALVSHCpswOLO8rWFIihJA-Z43d_q59PoTNlvnrUVF=w120-h120-l90-rj"
        "marathi" in label ->
            "https://i.ytimg.com/vi/SRKqCi9-aeg/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3lg_pIgHLVg514QuZpqDWFs03DHXw"
        "punjabi" in label ->
            "https://i.ytimg.com/vi/JQ922u24pH8/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3k55rXpOx8UtU7xpry42BhYfR2EZw"
        "tamil" in label ->
            "https://lh3.googleusercontent.com/wBG4jypwBcEGHd-qSbM2_4B46WPEhlOCjusCOEkxdnsoIC4WLS9LmFARZsE854pB-vAEYlsp4x2yiHE=w120-h120-p-l90-rj"
        "telugu" in label ->
            "https://yt3.googleusercontent.com/CdnTrpYIv-ZumLEqKXb502AOOd5ec3kp91VgMpfl5lnOCWrQg0twoJDiiQctBQ6KpUpTd0eM7bdBnds=w120-h120-l90-rj"

        "desi hip-hop" in label || "desi hip hop" in label ->
            "https://yt3.googleusercontent.com/cD8eFPDqoVhg5AXB7GN8fONZVV6LIxqCLww1V754H2djjQdLLmhth1ucWwHuLMhsUH4kJ_2YivwTrAk=w544-h544-l90-rj"
        "devotional" in label ->
            "https://yt3.googleusercontent.com/CXTdaEBZHvJREVPpI7epDp4Sqv8oy2eHguv1-rH2Pjy6JAHZNr60BEr4Z5actaBr7UhkhlVamPrFOnjZ=w120-h120-l90-rj"
        "family" in label ->
            "https://yt3.googleusercontent.com/dDwLaiGIjQwZTku4-Zj0moP-LnYXoAlDvbrNKVCVs2kpV2SzdcCySUAwlfOrjMLMEq6ubyYHR7QnH3I=w120-h120-l90-rj"
        "ghazal" in label || "sufi" in label ->
            "https://yt3.googleusercontent.com/ovcYuUOnxjVXIApysRqshE_laShvabvSbNa4eXu_QBFjP7j3_SGhp0L1rRvAiol1MyIYOid0rLpXrXXW=w544-h544-l90-rj"
        "indian indie" in label ->
            "https://yt3.googleusercontent.com/-O9wZ1lc0XI9mEzJaNrQbxf8gaapV0nz-iisPVgXUl0u59vGuGgmlb8hfXgnyhK451TR6X6Lbg=s1200"
        "indian pop" in label ->
            "https://yt3.googleusercontent.com/k8T1iodf5nMMksDlIjS7z0T4uUGi0IWvfzz6H2QgFHs1lv9kjgd5gXRs05lC7TBP_Csv4dsu0K8nr3yqRA=w544-h544-l90-rj"
        "monsoon" in label ->
            "https://yt3.googleusercontent.com/vrtDD6cpMCYeP7f7SImfbNrfiSjGPT6hRH8cEB2ayKGeUwvOpckqM3Z6CT6V8if79vPxt3p2tnw3zfti=w544-h544-l90-rj"

        "classical" in label ->
            "https://lh3.googleusercontent.com/Z_MIQT_NQBhEP5PsULMz829VblbsqWgibZXRSgwWhYImkYJYq6DUwUvSkg4-0RJImuZFbrQqvZXetg=w120-h120-p-l90-rj"
        "country" in label || "americana" in label ->
            "https://yt3.googleusercontent.com/JHAV9fESXYj_ewEC9HYdceX_9E0LQIgjixhvxxRFDO4S_aAqq1ySb8pCxthYSHy2-11EKJLqipLEVfk=w120-h120-l90-rj"
        "dance" in label || "electronic" in label || "edm" in label ->
            "https://yt3.googleusercontent.com/VmcOQDfSnyBT2ObpVAQv7A2IZI0U41HnHIrplWW3hRbyLAfCxo5Nzu0uy2U2x5pOMCo7P_vaA8qzDXji=w544-h544-l90-rj"
        "decades" in label ->
            "https://yt3.googleusercontent.com/D8B3OUAetDwJxEsbPPo1n-uipZZeYjnhRdr0tV_ldP-T5Mujn7enMg_swnuvCRozQsPYzO2PzIPeU884=w544-h544-l90-rj"
        "folk" in label || "acoustic" in label ->
            "https://i.ytimg.com/vi/8UjJBh_GO2k/sddefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCghqEJQEGHgg6AJIWg&rs=AMzJL3mqEOs6DltpzTfq2yZX69QsJ2pUbA"
        "hip-hop" in label || "hip hop" in label || "rap" in label ->
            "https://yt3.googleusercontent.com/zOaDpfj2eyVVe1WX6_hRirEI0DZxghCjpg-wVOebZK3FS_Q7MJKddQ2z5MGLqcUlcWN9RlJME34xpRuA=w120-h120-l90-rj"
        "indie" in label || "alternative" in label ->
            "https://i.ytimg.com/vi/ocJWc7DgGp8/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3nrVm8fTxDaqW7cqO-pN9l156g9TQ"
        "j-pop" in label || "jpop" in label ->
            "https://yt3.googleusercontent.com/TdUFj3N68xAQWNhlHyX-7Z9roXUQ0ouJlv3_dHJfKbkzLmmRNIfxzqlUMeND2Z_wLeg333yvsg=w120-h120-l90-rj"
        "jazz" in label || "blues" in label ->
            "https://yt3.googleusercontent.com/ZKgKcRJr0BOAJAiKt3t2-a1f63LoI7FpKt1lqKoFH9uCR3Nl4mmZRIxRxqK7EzOJ5dK_uPaCMQgQCRCS=w120-h120-l90-rj"
        "k-pop" in label || "kpop" in label ->
            "https://yt3.googleusercontent.com/c7rpiHR2uLqq12hGkd3O_lnUaJav1pEw3_gLxLRsaii7rvD_N_JY5yiSw7Dxalxbe6ZIiwcE5k0=s1200"
        "latin" in label ->
            "https://yt3.googleusercontent.com/ploU_4iWpDoJlX3FOlwwd_yQcex0I8A0_665lePXAEBbNp1zn5g42eNwg5Q7lvYc2mG2--UNIYcIhww=w120-h120-p-l90-rj"
        "metal" in label ->
            "https://i.ytimg.com/pl_c/PLmXxqSJJq-yUwqtbp8MHBoTDoDULMoViq/studio_square_thumbnail.jpg?sqp=CJ3rw9IG-oaymwEKCMAWENQMIABIWqLzl_8DBgiOva_ABg&rs=AMzJL3n7cg8KNd-aBmA4zWF5X6PjiJPHIA"
        "pop" in label ->
            "https://yt3.googleusercontent.com/wxE4sWHvCcQiK92dPmiqZKLtp1yFwCm3dJb0Fv1kPNSAceFYfZxkF0au_UFSQLznSlsDIYvE=w120-h120-l90-rj"
        "r&b" in label || "soul" in label || "rnb" in label ->
            "https://i.ytimg.com/vi/nftGJDj8ho0/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3nGsZ1n-T0KIqDZeM_65QkVX6532Q"
        "reggae" in label || "caribbean" in label ->
            "https://i.ytimg.com/vi/oFWwJJhUAxM/hqdefault.jpg?sqp=-oaymwEWCJADEOEBIAQqCggAEOADGC0guwJIWg&rs=AMzJL3nbZKER-Hy4_po0ON-pwiZDW4yW6w"
        "rock" in label ->
            "https://yt3.googleusercontent.com/QUGEA4FQc0BoAlHXCe71o85DIpcjDplPP_imjTkxsxZef4eAoyo4QIKTWHoU6jM0pCB5H1Fe3Uc=s1200"
        else -> null
    }
}
