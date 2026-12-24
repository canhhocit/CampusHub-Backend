-- Repair only the original Java textbook seed, including its detail gallery.
UPDATE product_images
SET image_url = 'https://images.unsplash.com/photo-1497633762265-9d179a990aa6?w=600&auto=format&fit=crop&q=80'
WHERE image_url = 'https://images.unsplash.com/photo-1532012164546-f432f2e3edd4?w=600&auto=format&fit=crop&q=80'
  AND product_id IN (
    SELECT p.id FROM products p JOIN users u ON u.id = p.owner_id
    WHERE u.username = 'user02' AND p.title = 'Giáo trình Lập trình Hướng đối tượng Java & C++'
  );

UPDATE products
SET image_url = 'https://images.unsplash.com/photo-1497633762265-9d179a990aa6?w=600&auto=format&fit=crop&q=80'
WHERE image_url = 'https://images.unsplash.com/photo-1532012164546-f432f2e3edd4?w=600&auto=format&fit=crop&q=80'
  AND title = 'Giáo trình Lập trình Hướng đối tượng Java & C++'
  AND owner_id IN (SELECT id FROM users WHERE username = 'user02');
