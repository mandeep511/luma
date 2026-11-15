### Pool of 7 clips (chance R@1 = 0.143)

| split | strategy | R@1 | R@3 | MRR | rank delta vs frame-max |
|---|---|---|---|---|---|
| scene | frame-max reference | 1.000 | 1.000 | 1.000 | 0 |
| scene | first_frame | 0.857 | 1.000 | 0.929 | +0.14 |
| scene | mean_4 | 1.000 | 1.000 | 1.000 | +0.00 |
| scene | mean_8 | 1.000 | 1.000 | 1.000 | +0.00 |
| scene | wmean_8_mid_up | 1.000 | 1.000 | 1.000 | +0.00 |
| scene | max_8 | 0.714 | 0.857 | 0.821 | +0.57 |
| scene | native_fps1 | 1.000 | 1.000 | 1.000 | +0.00 |
| scene | native_fps0.5 | 1.000 | 1.000 | 1.000 | +0.00 |
| scene | native_fps2 | 1.000 | 1.000 | 1.000 | +0.00 |
| scene | pca_mean_std_8 | 1.000 | 1.000 | 1.000 | +0.00 |
| temporal | frame-max reference | 1.000 | 1.000 | 1.000 | 0 |
| temporal | first_frame | 0.857 | 1.000 | 0.929 | +0.14 |
| temporal | mean_4 | 1.000 | 1.000 | 1.000 | +0.00 |
| temporal | mean_8 | 1.000 | 1.000 | 1.000 | +0.00 |
| temporal | wmean_8_mid_up | 1.000 | 1.000 | 1.000 | +0.00 |
| temporal | max_8 | 0.857 | 1.000 | 0.905 | +0.29 |
| temporal | native_fps1 | 1.000 | 1.000 | 1.000 | +0.00 |
| temporal | native_fps0.5 | 1.000 | 1.000 | 1.000 | +0.00 |
| temporal | native_fps2 | 1.000 | 1.000 | 1.000 | +0.00 |
| temporal | pca_mean_std_8 | 1.000 | 1.000 | 1.000 | +0.00 |
| all | frame-max reference | 1.000 | 1.000 | 1.000 | 0 |
| all | first_frame | 0.857 | 1.000 | 0.929 | +0.14 |
| all | mean_4 | 1.000 | 1.000 | 1.000 | +0.00 |
| all | mean_8 | 1.000 | 1.000 | 1.000 | +0.00 |
| all | wmean_8_mid_up | 1.000 | 1.000 | 1.000 | +0.00 |
| all | max_8 | 0.786 | 0.929 | 0.863 | +0.43 |
| all | native_fps1 | 1.000 | 1.000 | 1.000 | +0.00 |
| all | native_fps0.5 | 1.000 | 1.000 | 1.000 | +0.00 |
| all | native_fps2 | 1.000 | 1.000 | 1.000 | +0.00 |
| all | pca_mean_std_8 | 1.000 | 1.000 | 1.000 | +0.00 |

### Pool of 40 (33 stills + 7 clips), one relevant clip per query; chance R@1 = 0.025

| split | strategy | R@1 | R@3 | MRR | margin top1-top2 |
|---|---|---|---|---|---|
| scene | frame-max reference | 0.857 | 1.000 | 0.929 | 0.0906 |
| scene | first_frame | 0.571 | 0.857 | 0.738 | 0.0697 |
| scene | mean_4 | 1.000 | 1.000 | 1.000 | 0.0997 |
| scene | mean_8 | 1.000 | 1.000 | 1.000 | 0.0976 |
| scene | wmean_8_mid_up | 1.000 | 1.000 | 1.000 | 0.0985 |
| scene | max_8 | 0.571 | 0.714 | 0.666 | 0.0431 |
| scene | native_fps1 | 0.857 | 0.857 | 0.893 | 0.0797 |
| scene | native_fps0.5 | 0.857 | 0.857 | 0.893 | 0.0789 |
| scene | native_fps2 | 0.857 | 0.857 | 0.893 | 0.0796 |
| temporal | frame-max reference | 1.000 | 1.000 | 1.000 | 0.0808 |
| temporal | first_frame | 0.714 | 0.857 | 0.810 | 0.0609 |
| temporal | mean_4 | 1.000 | 1.000 | 1.000 | 0.0917 |
| temporal | mean_8 | 1.000 | 1.000 | 1.000 | 0.0869 |
| temporal | wmean_8_mid_up | 1.000 | 1.000 | 1.000 | 0.0847 |
| temporal | max_8 | 0.714 | 0.857 | 0.795 | 0.0437 |
| temporal | native_fps1 | 1.000 | 1.000 | 1.000 | 0.0823 |
| temporal | native_fps0.5 | 1.000 | 1.000 | 1.000 | 0.0811 |
| temporal | native_fps2 | 1.000 | 1.000 | 1.000 | 0.0824 |
| all | frame-max reference | 0.929 | 1.000 | 0.964 | 0.0857 |
| all | first_frame | 0.643 | 0.857 | 0.774 | 0.0653 |
| all | mean_4 | 1.000 | 1.000 | 1.000 | 0.0957 |
| all | mean_8 | 1.000 | 1.000 | 1.000 | 0.0922 |
| all | wmean_8_mid_up | 1.000 | 1.000 | 1.000 | 0.0916 |
| all | max_8 | 0.643 | 0.786 | 0.730 | 0.0434 |
| all | native_fps1 | 0.929 | 0.929 | 0.946 | 0.0810 |
| all | native_fps0.5 | 0.929 | 0.929 | 0.946 | 0.0800 |
| all | native_fps2 | 0.929 | 0.929 | 0.946 | 0.0810 |

### image -> video (cropped still from t=5 s)

| strategy | R@1 pool7 | R@1 pool40 |
|---|---|---|
| first_frame | 0.857 | 0.714 |
| mean_4 | 1.000 | 1.000 |
| mean_8 | 1.000 | 1.000 |
| wmean_8_mid_up | 1.000 | 1.000 |
| max_8 | 0.857 | 0.857 |
| native_fps1 | 1.000 | 1.000 |
| native_fps0.5 | 1.000 | 1.000 |
| native_fps2 | 1.000 | 1.000 |

### clustering

| set | k-means silhouette (cosine) | agglomerative silhouette (cosine) |
|---|---|---|
| 33 stills | 0.218 | 0.176 |
| 33 stills + 7 pooled clips (40) | 0.209 | 0.158 |

Clips whose nearest still is not in an expected family: 1/7

| clip | family | top-3 nearest stills (index, family, cos) |
|---|---|---|
| dog_drinking | dog | 6 dog 0.697, 11 beach 0.695, 9 beach 0.687 |
| ocean_waves | beach | 9 beach 0.817, 11 beach 0.780, 10 beach 0.762 |
| chicago_street | city_street | 29 night 0.720, 32 sign 0.683, 19 car 0.675 |
| mountain_lake | landscape | 9 beach 0.782, 11 beach 0.766, 27 night 0.721 |
| earth_from_space | night | 27 night 0.840, 9 beach 0.799, 10 beach 0.704 |
| bookshelf_office | interior | 25 interior 0.745, 24 interior 0.733, 26 interior 0.717 |
| crab_on_sand | animal | 9 beach 0.733, 11 beach 0.715, 10 beach 0.713 |

### collapse check (pairwise cosine off-diagonal)

| set | min | mean | max |
|---|---|---|---|
| video_mean8_pairs | 0.633 | 0.714 | 0.780 |
| image_pairs | 0.490 | 0.605 | 0.946 |